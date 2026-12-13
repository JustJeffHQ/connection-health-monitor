package com.justjeffhq.chm.watchdog

enum class WatchCategory(val label: String) {
    MEMORY("Memory / LMK"),
    NETWORK("Network Handover"),
    THERMAL("Thermal & Power")
}

data class WatchConfig(
    val trackMemory: Boolean = true,
    val trackNetwork: Boolean = true,
    val trackThermals: Boolean = true,
    val durationSeconds: Int = 60
) {
    val hasAnyEnabled: Boolean
        get() = trackMemory || trackNetwork || trackThermals
}

enum class EventSeverity { INFO, WARNING, CRITICAL }

data class WatchEvent(
    val elapsedSeconds: Int,
    val category: WatchCategory,
    val title: String,
    val detail: String,
    val severity: EventSeverity = EventSeverity.INFO
)

data class WatchdogUiState(
    val isRunning: Boolean = false,
    val secondsRemaining: Int = 60,
    val config: WatchConfig = WatchConfig(),
    val events: List<WatchEvent> = emptyList(),
    val completedNaturally: Boolean = false,
    val minFreeRamMb: Long? = null,
    val endFreeRamMb: Long? = null
)

