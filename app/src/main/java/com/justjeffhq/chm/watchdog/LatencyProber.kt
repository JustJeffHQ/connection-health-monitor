package com.justjeffhq.chm

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToLong

data class PingResult(
    val pingMs: Long,         // -1L if unreachable or timed out
    val hostUsed: String,
    val isTimeout: Boolean
)

object LatencyProber {

    // Anycast edge endpoints with low global RTT and high uptime
    private val DEFAULT_ENDPOINTS = listOf(
        "1.1.1.1" to 443,     // Cloudflare Anycast
        "8.8.8.8" to 443      // Google Public DNS Anycast
    )

    private const val CONNECT_TIMEOUT_MS = 1_500

    /**
     * Measures pure TCP SYN -> SYN-ACK round-trip latency in milliseconds.
     * Uses SystemClock.elapsedRealtime() so device sleep/NTP clock shifts cannot skew RTT.
     */
    suspend fun measureTcpLatency(
        endpoints: List<Pair<String, Int>> = DEFAULT_ENDPOINTS,
        timeoutMs: Int = CONNECT_TIMEOUT_MS
    ): PingResult = withContext(Dispatchers.IO) {
        for ((host, port) in endpoints) {
            val rtt = singleTcpHandshake(host, port, timeoutMs)
            if (rtt >= 0L) {
                return@withContext PingResult(
                    pingMs = rtt,
                    hostUsed = host,
                    isTimeout = false
                )
            }
        }

        PingResult(
            pingMs = -1L,
            hostUsed = endpoints.firstOrNull()?.first ?: "unknown",
            isTimeout = true
        )
    }

    /**
     * Takes [samples] consecutive TCP handshakes and returns the median RTT.
     * Good for pre-flight checks to filter out a single cellular radio wake-up spike.
     */
    suspend fun measureMedianLatency(
        samples: Int = 3,
        host: String = "1.1.1.1",
        port: Int = 443,
        timeoutMs: Int = CONNECT_TIMEOUT_MS
    ): PingResult = withContext(Dispatchers.IO) {
        val validRtts = mutableListOf<Long>()

        repeat(samples.coerceIn(1, 5)) {
            val rtt = singleTcpHandshake(host, port, timeoutMs)
            if (rtt >= 0L) validRtts.add(rtt)
        }

        if (validRtts.isEmpty()) {
            return@withContext PingResult(pingMs = -1L, hostUsed = host, isTimeout = true)
        }

        validRtts.sort()
        val median = validRtts[validRtts.size / 2]
        PingResult(pingMs = median, hostUsed = host, isTimeout = false)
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
                // Ignore close errors
            }
        }
    }
}
