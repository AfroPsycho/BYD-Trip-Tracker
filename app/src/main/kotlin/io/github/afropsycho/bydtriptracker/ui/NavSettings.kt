// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.Maneuver
import io.github.afropsycho.bydtriptracker.core.nav.Phrases
import io.github.afropsycho.bydtriptracker.core.nav.RouteStep
import io.github.afropsycho.bydtriptracker.nav.BuiltInSpeech
import io.github.afropsycho.bydtriptracker.nav.Cluster
import io.github.afropsycho.bydtriptracker.nav.MapServices
import io.github.afropsycho.bydtriptracker.nav.MapWidget
import io.github.afropsycho.bydtriptracker.nav.NavProblem
import io.github.afropsycho.bydtriptracker.nav.NavSound
import io.github.afropsycho.bydtriptracker.nav.Quota
import io.github.afropsycho.bydtriptracker.nav.RerouteLog
import io.github.afropsycho.bydtriptracker.nav.UsageCounter
import io.github.afropsycho.bydtriptracker.nav.Voice
import io.github.afropsycho.bydtriptracker.video.AdbState
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.launch
import java.util.Locale

/** The map outside the app: the small window, and the widget where the home screen takes one. */
@Composable
fun MapWindowPanel() {
    val context = LocalContext.current
    val widgets = remember { AppWidgetManager.getInstance(context) }
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.set_window), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.set_window_hint), fontSize = 13.sp, color = AppColors.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigOutlinedButton(stringResource(R.string.set_window_open), { floatMap(context) })
            if (widgets?.isRequestPinAppWidgetSupported == true) {
                BigOutlinedButton(stringResource(R.string.set_widget_add), {
                    widgets.requestPinAppWidget(ComponentName(context, MapWidget::class.java), null, null)
                })
            }
        }
    }
}

/** The navigation part of the settings: the TomTom key, what it has been used for, and a voice test. */
@Composable
fun NavSettingsPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }
    val usage = remember { UsageCounter(context) }
    var key by remember { mutableStateOf(prefs.tomTomKey) }
    var tomTomMap by remember { mutableStateOf(prefs.tomTomMap) }
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<NavProblem?>(null) }
    var used by remember { mutableStateOf(Quota.values().map { usage.used(it) }) }
    val voiceStatus by Voice.status.collectAsStateWithLifecycle()
    val voice = remember { arrayOfNulls<Voice>(1) }
    val startedAfter by BuiltInSpeech.startedAfterMs.collectAsStateWithLifecycle()
    val reroutes = remember { RerouteLog(context).entries }
    var voiceTried by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { voice[0]?.close() } }

    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.set_nav), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.set_nav_hint), fontSize = 13.sp, color = AppColors.Muted)
        OutlinedTextField(
            value = key,
            onValueChange = {
                key = it
                prefs.tomTomKey = it
                checked = false
                problem = null
            },
            label = { Text(stringResource(R.string.set_tomtom_key)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            BigOutlinedButton(stringResource(R.string.set_tomtom_check), {
                if (!checking) {
                    checking = true
                    checked = false
                    scope.launch {
                        problem = MapServices(context).checkKey()
                        checked = true
                        checking = false
                        used = Quota.values().map { usage.used(it) }
                    }
                }
            })
            BigOutlinedButton(stringResource(R.string.set_voice_test), {
                val locale = LocaleHelper.resolve(prefs.language)
                val turkish = locale.language == "tr"
                val v = voice[0] ?: Voice(context, if (turkish) locale else Locale.US).also { voice[0] = it }
                v.say(Phrases(turkish).sentence(RouteStep(0.0, 0.0, Maneuver.RIGHT), 300.0, null))
                voiceTried = true
            })
        }
        var channel by remember { mutableStateOf(prefs.voiceNavChannel) }
        var pausing by remember { mutableStateOf(prefs.voicePausesMusic) }
        fun again() {
            // The next test makes a new voice with the new choice.
            voice[0]?.close()
            voice[0] = null
        }
        if (NavSound.channel != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.set_voice_channel), Modifier.weight(1f), fontSize = 15.sp)
                Switch(checked = channel, onCheckedChange = { channel = it; prefs.voiceNavChannel = it; again() })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.set_voice_pause), Modifier.weight(1f), fontSize = 15.sp)
            Switch(checked = pausing, onCheckedChange = { pausing = it; prefs.voicePausesMusic = it; again() })
        }
        if (Cluster.available(context)) {
            var onCluster by remember { mutableStateOf(prefs.clusterCard) }
            val adb by EngineControl.adb.collectAsStateWithLifecycle()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.set_cluster), Modifier.weight(1f), fontSize = 15.sp)
                Switch(checked = onCluster, onCheckedChange = { onCluster = it; prefs.clusterCard = it })
            }
            if (onCluster) {
                var ownMap by remember { mutableStateOf(prefs.clusterMap) }
                var always by remember { mutableStateOf(prefs.clusterAlways) }
                val noMap by Cluster.noMap.collectAsStateWithLifecycle()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.set_cluster_map), Modifier.weight(1f), fontSize = 15.sp)
                    Switch(checked = ownMap, onCheckedChange = { ownMap = it; prefs.clusterMap = it; Cluster.tryMapAgain() })
                }
                if (ownMap) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.set_cluster_always), Modifier.weight(1f), fontSize = 15.sp)
                        Switch(checked = always, onCheckedChange = { always = it; prefs.clusterAlways = it })
                    }
                    if (noMap) Text(stringResource(R.string.set_cluster_no_map), fontSize = 13.sp, color = AppColors.Warn)
                }
            }
            if (onCluster && adb != AdbState.ALLOWED) Text(stringResource(R.string.set_cluster_adb), fontSize = 13.sp, color = AppColors.Warn)
        }
        when {
            checking -> Text(stringResource(R.string.nav_searching), fontSize = 14.sp, color = AppColors.Muted)
            checked && problem == null -> Text(stringResource(R.string.set_tomtom_ok), fontSize = 14.sp, color = AppColors.Accent)
        }
        problem?.let { ProblemText(it, helped = false) }
        if (voiceTried) {
            VoiceWarning(voiceStatus)
            startedAfter?.let {
                Text(stringResource(R.string.set_voice_time, Fmt.num(it / 1000.0)), fontSize = 14.sp, color = AppColors.Muted)
            }
        }
        Text(
            stringResource(
                R.string.set_nav_usage,
                "${used[Quota.ROUTE.ordinal]} / ${Quota.ROUTE.free}",
                "${used[Quota.SUGGEST.ordinal]} / ${Quota.SUGGEST.free}",
                "${used[Quota.DETAILS.ordinal]} / ${Quota.DETAILS.free}",
            ),
            fontSize = 13.sp, color = AppColors.Muted,
        )
        if (reroutes.isNotEmpty()) {
            Text(stringResource(R.string.set_reroutes), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            for (e in reroutes.take(8)) {
                Text(
                    stringResource(
                        R.string.set_reroute_line, Fmt.dateTime(e.atMs), Fmt.num(e.noticedMs / 1000.0), Fmt.num(e.answeredMs / 1000.0),
                        e.requests, if (e.tomTom) "TomTom" else "Valhalla",
                    ),
                    fontSize = 13.sp, color = AppColors.Muted,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.set_tomtom_map), Modifier.weight(1f), fontSize = 15.sp)
            Switch(checked = tomTomMap, onCheckedChange = { tomTomMap = it; prefs.tomTomMap = it })
        }
    }
}
