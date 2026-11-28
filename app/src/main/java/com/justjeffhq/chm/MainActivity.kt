package com.justjeffhq.chm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.justjeffhq.chm.core.model.DiagnosticCheck
import com.justjeffhq.chm.core.model.DiagnosticReport
import com.justjeffhq.chm.core.model.Status
import com.justjeffhq.chm.ui.dashboard.PreFlightScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var report by remember { mutableStateOf(sampleInitialReport()) }

                PreFlightScreen(
                    report = report,
                    onRunChecksClick = {
                        report = sampleRefreshedReport()
                    }
                )
            }
        }
    }

    private fun sampleInitialReport(): DiagnosticReport = DiagnosticReport(
        checks = listOf(
            DiagnosticCheck(
                id = "net_dns",
                category = "Module A • Network",
                title = "Private DNS & MMP Reachability",
                status = Status.PASS,
                summary = "No sinkhole DNS detected. Adjust & AppsFlyer endpoints reachable.",
                technicalDetail = "Private DNS: Automatic | TLS handshake: 42ms"
            ),
            DiagnosticCheck(
                id = "sys_oem",
                category = "Module B • System & OEM",
                title = "Background Battery & LMK Headroom",
                status = Status.WARN,
                summary = "Samsung OneUI background restrictions active on browser.",
                technicalDetail = "Available RAM: 38% | Standby Bucket: ACTIVE",
                remediationAction = "Add Chrome & target game to Samsung 'Never sleeping apps'."
            ),
            DiagnosticCheck(
                id = "attr_gaid",
                category = "Module C • Attribution",
                title = "Play Services & Install Referrer",
                status = Status.PASS,
                summary = "Google Play Services healthy; Advertising ID exposed.",
                technicalDetail = "GMS Status: SUCCESS | Limit Ad Tracking: false"
            )
        )
    )

    private fun sampleRefreshedReport(): DiagnosticReport = DiagnosticReport(
        checks = sampleInitialReport().checks.map { check ->
            if (check.id == "sys_oem") {
                check.copy(
                    status = Status.PASS,
                    summary = "Re-check complete: Memory headroom optimal for install handoff.",
                    remediationAction = null
                )
            } else {
                check
            }
        }
    )
}
