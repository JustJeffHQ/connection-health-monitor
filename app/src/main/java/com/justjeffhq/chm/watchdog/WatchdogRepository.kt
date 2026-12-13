package com.justjeffhq.chm.watchdog

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object WatchdogRepository {
    private val _state = MutableStateFlow(WatchdogUiState())
    val state: StateFlow<WatchdogUiState> = _state.asStateFlow()

    fun updateConfig(transform: (WatchConfig) -> WatchConfig) {
        if (_state.value.isRunning) return
        _state.update { it.copy(config = transform(it.config)) }
    }

    fun markStarted(config: WatchConfig) {
        _state.value = WatchdogUiState(
            isRunning = true,
            secondsRemaining = config.durationSeconds,
            config = config,
            events = emptyList(),
            completedNaturally = false,
            minFreeRamMb = null,
            endFreeRamMb = null
        )
    }

    fun updateSecondsRemaining(seconds: Int) {
        _state.update { it.copy(secondsRemaining = seconds) }
    }

    fun recordMemorySample(availMb: Long) {
        _state.update { current ->
            val newMin = current.minFreeRamMb?.let { minOf(it, availMb) } ?: availMb
            current.copy(minFreeRamMb = newMin, endFreeRamMb = availMb)
        }
    }

    fun appendEvent(event: WatchEvent) {
        _state.update { it.copy(events = it.events + event) }
    }

    fun markStopped(completedNaturally: Boolean) {
        _state.update {
            it.copy(
                isRunning = false,
                secondsRemaining = if (completedNaturally) 0 else it.secondsRemaining,
                completedNaturally = completedNaturally
            )
        }
    }

    fun formatPlainTextReport(): String = buildString {
        val s = _state.value
        appendLine("=== 60s Handoff Watch Report ===")
        appendLine("Monitors: Mem=${s.config.trackMemory}, Net=${s.config.trackNetwork}, Therm=${s.config.trackThermals}")
        if (s.config.trackMemory && s.minFreeRamMb != null && s.endFreeRamMb != null) {
            appendLine("RAM Summary: Lowest=${s.minFreeRamMb} MB free | Ending=${s.endFreeRamMb} MB free")
        }
        appendLine("Events logged: ${s.events.size}")
        appendLine("--------------------------------")
        if (s.events.isEmpty()) {
            appendLine("No anomalies detected during window.")
        } else {
            s.events.forEach { e ->
                appendLine("[+${e.elapsedSeconds}s] [${e.category.label}] ${e.title} - ${e.detail}")
            }
        }
    }
}
