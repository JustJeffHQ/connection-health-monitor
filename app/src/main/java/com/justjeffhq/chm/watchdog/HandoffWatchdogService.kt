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
