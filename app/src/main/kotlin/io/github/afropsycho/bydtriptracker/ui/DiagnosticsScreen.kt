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
import androidx.compose.runtime.DisposableEffect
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
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.nav.Voice
import io.github.afropsycho.bydtriptracker.video.CarTests
import io.github.afropsycho.bydtriptracker.recorder.MeasureLog
import io.github.afropsycho.bydtriptracker.vehicle.Probe
import io.github.afropsycho.bydtriptracker.vehicle.Probe2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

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
    val chooser = stringResource(R.string.share_chooser)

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
        TestButtons(!running) { name, work -> runProbe(name, work) }
        Text(stringResource(R.string.diag2_intro), fontSize = 13.sp, color = AppColors.Muted)
        MeasurePanel()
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

/** The engine and battery numbers of the last drive, to send to the person's own Telegram or to another app. */
@Composable
private fun MeasurePanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember { MeasureLog.files(context).firstOrNull() }
    val chooser = stringResource(R.string.share_chooser)
    var note by remember { mutableStateOf<Int?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.measure_title), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.measure_hint), fontSize = 13.sp, color = AppColors.Muted)
        if (file == null) {
            Text(stringResource(R.string.measure_none), fontSize = 14.sp)
            return@Panel
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(file.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (BotLink.isPaired(context)) {
                BigOutlinedButton(stringResource(R.string.measure_telegram), {
                    if (note != R.string.measure_sending) {
                        note = R.string.measure_sending
                        scope.launch { note = if (BotLink.sendFile(context, file)) R.string.measure_sent else R.string.measure_failed }
                    }
                })
            }
            BigOutlinedButton(stringResource(R.string.measure_share), {
                scope.launch {
                    val text = withContext(Dispatchers.IO) {
                        try {
                            file.readText()
                        } catch (_: IOException) {
                            null
                        }
                    }
                    if (text != null) FileShare.saveAndShare(context, file.name, "text/csv", text, chooser)
                }
            })
        }
        note?.let { Text(stringResource(it), fontSize = 14.sp, color = if (it == R.string.measure_failed) AppColors.Warn else AppColors.Accent) }
    }
}

/** Three things that only the real car can answer: the navigation channel, the cameras, and the tyres. */
@Composable
private fun TestButtons(free: Boolean, run: (String, () -> String) -> Unit) {
    val context = LocalContext.current
    val voice = remember { arrayOfNulls<Voice>(1) }
    DisposableEffect(Unit) { onDispose { voice[0]?.close() } }
    val locale = context.resources.configuration.locales[0]
    val sentence = stringResource(R.string.try_sound_text)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        BigOutlinedButton(stringResource(R.string.try_sound), {
            val v = voice[0] ?: Voice(context, if (locale.language == "tr") locale else Locale.US).also { voice[0] = it }
            v.say(sentence)
        })
        BigOutlinedButton(stringResource(R.string.try_camera), { if (free) run("byd-trip-tracker-camera.txt") { CarTests.camera(context) } })
        BigOutlinedButton(stringResource(R.string.try_tyres), { if (free) run("byd-trip-tracker-tyres.txt") { CarTests.tyres(context) } })
    }
}
