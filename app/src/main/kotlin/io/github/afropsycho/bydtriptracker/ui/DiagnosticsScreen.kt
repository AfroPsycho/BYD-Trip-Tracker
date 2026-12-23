// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.vehicle.Probe
import io.github.afropsycho.bydtriptracker.vehicle.Probe2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads what this car allows an ordinary app to see and writes it as a text report. The report is
 * what the later vehicle-data version is built from, so please send it back after running it once.
 */
@Composable
fun DiagnosticsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }
    var savedPath by remember { mutableStateOf<String?>(null) }
    var reportFile by remember { mutableStateOf("byd-trip-tracker-diagnostics.txt") }
    val chooser = stringResource(R.string.export_chooser)

    // Runs a probe off the main thread, shows the text and saves it next to the app's files.
    fun runProbe(fileName: String, probe: () -> String) {
        if (running) return
        running = true
        reportFile = fileName
        scope.launch {
            val text = withContext(Dispatchers.IO) { probe() }
            report = text
            savedPath = withContext(Dispatchers.IO) {
                try {
                    val dir = context.getExternalFilesDir("diagnostics") ?: File(context.filesDir, "diagnostics")
                    dir.mkdirs()
                    val f = File(dir, fileName)
                    f.writeText(text)
                    f.absolutePath
                } catch (_: Exception) {
                    null
                }
            }
            running = false
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.nav_diag), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.diag_intro), fontSize = 14.sp, color = AppColors.Muted)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            BigButton(stringResource(R.string.diag_run), {
                runProbe("byd-trip-tracker-diagnostics.txt") { Probe.run(context) }
            })
            BigOutlinedButton(stringResource(R.string.diag2_run), {
                runProbe("byd-trip-tracker-diagnostics-phase2.txt") { Probe2.run(context) }
            })
            if (report.isNotEmpty()) {
                BigOutlinedButton(stringResource(R.string.diag_share), {
                    FileShare.saveAndShare(context, reportFile, "text/plain", report, chooser)
                })
            }
            if (running) CircularProgressIndicator()
        }
        Text(stringResource(R.string.diag2_intro), fontSize = 13.sp, color = AppColors.Muted)
        savedPath?.let { Text(stringResource(R.string.diag_saved, it), fontSize = 13.sp, color = AppColors.Accent) }

        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(AppColors.Panel)
                .padding(10.dp)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState()),
        ) {
            Text(
                if (report.isEmpty()) stringResource(R.string.diag_empty) else report,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
    }
}
