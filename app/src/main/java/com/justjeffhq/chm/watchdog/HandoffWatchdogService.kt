package com.justjeffhq.chm.watchdog

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HandoffWatchdogService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var startTimeMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopWatchdog(completedNaturally = false)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (WatchdogRepository.state.value.isRunning) return START_NOT_STICKY
                val config = WatchConfig(
                    trackMemory = intent.getBooleanExtra(EXTRA_MEMORY, true),
                    trackNetwork = intent.getBooleanExtra(EXTRA_NETWORK, true),
                    trackThermals = intent.getBooleanExtra(EXTRA_THERMALS, true),
                    durationSeconds = 60
                )
                if (!config.hasAnyEnabled) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startWatchdog(config)
            }
        }
        return START_NOT_STICKY
    }

    private fun startWatchdog(config: WatchConfig) {
        createNotificationChannel()
        val notification = buildNotification(config.durationSeconds)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startTimeMs = System.currentTimeMillis()
        WatchdogRepository.markStarted(config)

        if (config.trackNetwork) registerNetworkMonitor()

        watchJob = serviceScope.launch {
            var elapsed = 0
            while (isActive && elapsed < config.durationSeconds) {
                if (elapsed % 2 == 0) {
                    if (config.trackMemory) sampleMemory(elapsed)
                    if (config.trackThermals) sampleThermals(elapsed)
                }
                delay(1000L)
                elapsed++
                val remaining = config.durationSeconds - elapsed
                WatchdogRepository.updateSecondsRemaining(remaining)
                updateNotification(remaining)
            }
            stopWatchdog(completedNaturally = true)
        }
    }

    private fun stopWatchdog(completedNaturally: Boolean) {
        if (WatchdogRepository.state.value.config.trackMemory) {
            val elapsed = 60 - WatchdogRepository.state.value.secondsRemaining
            sampleMemory(elapsed)
        }
        watchJob?.cancel()
        watchJob = null
        unregisterNetworkMonitor()
        WatchdogRepository.markStopped(completedNaturally)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sampleMemory(elapsedSec: Int) {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val availMb = memInfo.availMem / (1024 * 1024)
        val thresholdMb = memInfo.threshold / (1024 * 1024)

        WatchdogRepository.recordMemorySample(availMb)

        when {
            memInfo.lowMemory || availMb <= thresholdMb -> {
                WatchdogRepository.appendEvent(
                    WatchEvent(
                        elapsedSec,
                        WatchCategory.MEMORY,
                        "LMK Danger Zone ($availMb MB free)",
                        "Free RAM hit system kill threshold ($thresholdMb MB). Browser tab at high risk.",
                        EventSeverity.CRITICAL
                    )
                )
            }
            availMb <= thresholdMb + 250 -> {
                WatchdogRepository.appendEvent(
                    WatchEvent(
                        elapsedSec,
                        WatchCategory.MEMORY,
                        "Tight RAM Headroom ($availMb MB free)",
                        "Approaching LMK threshold ($thresholdMb MB).",
                        EventSeverity.WARNING
                    )
                )
            }
            elapsedSec == 0 -> {
                WatchdogRepository.appendEvent(
                    WatchEvent(
                        0,
                        WatchCategory.MEMORY,
                        "Baseline RAM: $availMb MB free",
                        "System LMK threshold: $thresholdMb MB.",
                        EventSeverity.INFO
                    )
                )
            }
        }
    }

    private fun sampleThermals(elapsedSec: Int) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isPowerSaveMode && elapsedSec == 0) {
            WatchdogRepository.appendEvent(
                WatchEvent(
                    elapsedSec,
                    WatchCategory.THERMAL,
                    "Battery Saver Active",
                    "Background sync throttling may delay install referrer.",
                    EventSeverity.WARNING
                )
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val status = pm.currentThermalStatus
            if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
                WatchdogRepository.appendEvent(
                    WatchEvent(
                        elapsedSec,
                        WatchCategory.THERMAL,
                        "Thermal Throttling (Level $status)",
                        "CPU/modem throttling active during handoff.",
                        EventSeverity.WARNING
                    )
                )
            }
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val sec = ((System.currentTimeMillis() - startTimeMs) / 1000).toInt()
                WatchdogRepository.appendEvent(
                    WatchEvent(sec, WatchCategory.NETWORK, "Network Connected", "Active internet route verified.")
                )
            }

            override fun onLost(network: Network) {
                val sec = ((System.currentTimeMillis() - startTimeMs) / 1000).toInt()
                WatchdogRepository.appendEvent(
                    WatchEvent(
                        sec,
                        WatchCategory.NETWORK,
                        "Network Drop Detected",
                        "Connection lost mid-handoff. Attribution redirect may break.",
                        EventSeverity.CRITICAL
                    )
                )
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                    val sec = ((System.currentTimeMillis() - startTimeMs) / 1000).toInt()
                    WatchdogRepository.appendEvent(
                        WatchEvent(
                            sec,
                            WatchCategory.NETWORK,
                            "Captive Portal Triggered",
                            "Sign-in portal intercepting traffic.",
                            EventSeverity.CRITICAL
                        )
                    )
                }
            }
        }
        networkCallback = callback
        cm.registerNetworkCallback(request, callback)
    }

    private fun unregisterNetworkMonitor() {
        networkCallback?.let {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            runCatching { cm.unregisterNetworkCallback(it) }
        }
        networkCallback = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "60s Handoff Watchdog",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active telemetry during Play Store handoff window"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(secondsRemaining: Int): Notification {
        val stopIntent = Intent(this, HandoffWatchdogService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("60s Handoff Watch Active")
            .setContentText("Monitoring handoff stability (${secondsRemaining}s left)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .build()
    }

    private fun updateNotification(secondsRemaining: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(secondsRemaining))
    }

    override fun onDestroy() {
        serviceScope.cancel()
        unregisterNetworkMonitor()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "handoff_watchdog_channel"
        const val NOTIFICATION_ID = 6001
        const val ACTION_START = "com.justjeffhq.chm.ACTION_START_WATCH"
        const val ACTION_STOP = "com.justjeffhq.chm.ACTION_STOP_WATCH"
        const val EXTRA_MEMORY = "extra_memory"
        const val EXTRA_NETWORK = "extra_network"
        const val EXTRA_THERMALS = "extra_thermals"

        fun start(context: Context, config: WatchConfig) {
            val intent = Intent(context, HandoffWatchdogService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MEMORY, config.trackMemory)
                putExtra(EXTRA_NETWORK, config.trackNetwork)
                putExtra(EXTRA_THERMALS, config.trackThermals)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HandoffWatchdogService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
