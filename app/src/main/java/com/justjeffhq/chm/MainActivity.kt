package com.justjeffhq.chm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.justjeffhq.chm.core.model.DiagnosticCheck
import com.justjeffhq.chm.core.model.DiagnosticReport
import com.justjeffhq.chm.core.model.Status
import com.justjeffhq.chm.ui.dashboard.PreFlightScreen
import com.justjeffhq.chm.ui.oem.OemTrapsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var report by remember { mutableStateOf(sampleInitialReport()) }
                var selectedTab by remember { mutableIntStateOf(0) }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Text("🩺") },
                                label = { Text("Pre-Flight") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Text("🛡️") },
                                label = { Text("OEM Traps") }
                            )
                        }
                    }
                ) { innerPadding ->
                    when (selectedTab) {
                        0 -> PreFlightScreen(
                            report = report,
                            onRunChecksClick = {
                                report = sampleRefreshedReport()
                            },
                            modifier = Modifier.padding(innerPadding)
                        )
                        1 -> OemTrapsScreen(
                            modifier = Modifier.padding(innerPadding)
                        )
                    }
                }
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
                remediationAction = "Add Chrome & target game to Samsung 'Never sleeping apps'"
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
