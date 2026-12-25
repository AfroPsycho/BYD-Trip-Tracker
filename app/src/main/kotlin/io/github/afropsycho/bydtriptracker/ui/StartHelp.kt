// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.recorder.StartLog

/** Says on the first screen what keeps the app from recording by itself, with the way to the right page. */
@Composable
fun StartWarnings() {
    val context = LocalContext.current
    val log = remember { StartLog(context) }
    var help by remember { mutableStateOf(log.needsHelp) }
    var always by remember { mutableStateOf(StartLog.locationAlways(context)) }
    OnResume {
        help = log.needsHelp
        always = StartLog.locationAlways(context)
    }
    if (!always) {
        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.start_location_title), fontWeight = FontWeight.SemiBold, color = AppColors.Warn)
            Text(stringResource(R.string.start_location_body), fontSize = 14.sp)
            BigOutlinedButton(stringResource(R.string.start_location_open), { StartLog.openAppSettings(context) })
        }
    }
    if (help) {
        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.start_help_title), fontWeight = FontWeight.SemiBold, color = AppColors.Warn)
            Text(stringResource(R.string.start_help_body), fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton(stringResource(R.string.start_open_byd), { StartLog.openBydList(context) })
                BigOutlinedButton(stringResource(R.string.btn_dismiss), {
                    log.seen()
                    help = false
                })
            }
        }
    }
}

/** The way to BYD's page, and who started the recorder the last times. */
@Composable
fun StartHistory() {
    val context = LocalContext.current
    val entries = remember { StartLog(context).entries }
    BigOutlinedButton(stringResource(R.string.start_open_byd), { StartLog.openBydList(context) })
    if (entries.isEmpty()) return
    Text(stringResource(R.string.start_history), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    for (e in entries.take(8)) {
        val by = when (e.by) {
            StartLog.By.BOOT -> R.string.start_by_boot
            StartLog.By.SYSTEM -> R.string.start_by_system
            StartLog.By.PERSON -> R.string.start_by_person
        }
        Text(
            stringResource(R.string.start_line, Fmt.dateTime(e.atMs), stringResource(by), Fmt.duration(e.upS * 1000)) +
                if (e.afterInstall) "  ·  " + stringResource(R.string.start_after_install) else "",
            fontSize = 13.sp, color = AppColors.Muted,
        )
    }
}

/** Runs [block] each time the person comes back to the app. */
@Composable
private fun OnResume(block: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) block() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}
