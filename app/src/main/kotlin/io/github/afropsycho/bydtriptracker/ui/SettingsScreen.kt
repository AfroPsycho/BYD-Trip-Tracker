// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import java.util.Locale

@Composable
fun SettingsScreen(onLanguageChanged: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var language by remember { mutableStateOf(prefs.language) }
    var autoStart by remember { mutableStateOf(prefs.autoStart) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.nav_settings), fontSize = 26.sp, fontWeight = FontWeight.Bold)

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_language), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((code, label) in listOf("auto" to stringResource(R.string.lang_auto), "tr" to "Türkçe", "en" to "English")) {
                    FilterChip(
                        selected = language == code,
                        onClick = {
                            if (language != code) {
                                language = code
                                prefs.language = code
                                onLanguageChanged()
                            }
                        },
                        label = { Text(label) },
                    )
                }
            }
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_theme), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((code, label) in listOf("dark" to R.string.theme_dark, "light" to R.string.theme_light, "auto" to R.string.theme_auto)) {
                    FilterChip(
                        selected = AppColors.theme == code,
                        onClick = {
                            prefs.theme = code
                            AppColors.theme = code
                        },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        }

        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.set_autostart), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.set_autostart_hint), fontSize = 13.sp, color = AppColors.Muted)
                }
                Switch(checked = autoStart, onCheckedChange = { autoStart = it; prefs.autoStart = it })
            }
            StartHistory()
        }

        Panel(Modifier.fillMaxWidth()) {
            val allowed = overlayAllowed()
            Text(stringResource(R.string.set_trip_end), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(if (allowed) R.string.set_trip_end_on else R.string.set_trip_end_hint),
                fontSize = 13.sp, color = AppColors.Muted,
            )
            if (!allowed) BigOutlinedButton(stringResource(R.string.set_trip_end_allow), { askForOverlay(context) })
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_prices), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_prices_hint), fontSize = 13.sp, color = AppColors.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(stringResource(R.string.set_price_kwh), prefs.electricPrice.toDouble(), Modifier.weight(1f)) {
                    prefs.electricPrice = it.toFloat()
                }
                NumberField(stringResource(R.string.set_price_station), prefs.stationPrice.toDouble(), Modifier.weight(1f)) {
                    prefs.stationPrice = it.toFloat()
                }
                NumberField(stringResource(R.string.set_price_litre), prefs.fuelPrice.toDouble(), Modifier.weight(1f)) {
                    prefs.fuelPrice = it.toFloat()
                }
            }
            Text(stringResource(R.string.set_tank_hint), fontSize = 13.sp, color = AppColors.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Through the text, so that 18.3f is not shown as 18.299999.
                NumberField(stringResource(R.string.set_battery_kwh), prefs.batteryKwh.toString().toDouble(), Modifier.weight(1f)) {
                    if (it > 0) prefs.batteryKwh = it.toFloat()
                }
                NumberField(stringResource(R.string.set_fuel_tank), prefs.fuelTankL.toString().toDouble(), Modifier.weight(1f)) {
                    if (it > 0) prefs.fuelTankL = it.toFloat()
                }
            }
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_recording), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_auto_merge_hint), fontSize = 13.sp, color = AppColors.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(stringResource(R.string.set_still_minutes), prefs.endStillMinutes.toDouble(), Modifier.weight(1f)) {
                    prefs.endStillMinutes = it.toInt().coerceIn(Prefs.MIN_STILL_MINUTES, 120)
                    RecordingService.start(context, RecordingService.ACTION_RELOAD_CONFIG)
                }
                NumberField(stringResource(R.string.set_auto_merge), prefs.autoMergeMinutes.toDouble(), Modifier.weight(1f)) {
                    prefs.autoMergeMinutes = it.toInt().coerceIn(0, 120)
                }
                NumberField(stringResource(R.string.set_merge_hours), prefs.mergeGapHours.toDouble(), Modifier.weight(1f)) {
                    prefs.mergeGapHours = it.toInt().coerceIn(1, 72)
                }
                NumberField(stringResource(R.string.set_merge_metres), prefs.mergeDistanceM.toDouble(), Modifier.weight(1f)) {
                    prefs.mergeDistanceM = it.toInt().coerceIn(50, 5000)
                }
            }
        }

        NavSettingsPanel()

        MapWindowPanel()

        BotSettingsPanel()

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_map), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_map_hint), fontSize = 13.sp, color = AppColors.Muted)
            var tileUrl by remember { mutableStateOf(prefs.tileUrl) }
            var attribution by remember { mutableStateOf(prefs.tileAttribution) }
            OutlinedTextField(
                value = tileUrl,
                onValueChange = { tileUrl = it; prefs.tileUrl = it },
                label = { Text(stringResource(R.string.set_tile_url)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = attribution,
                onValueChange = { attribution = it; prefs.tileAttribution = it },
                label = { Text(stringResource(R.string.set_tile_attribution)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.set_map_restart), fontSize = 13.sp, color = AppColors.Muted)
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.nav_diag), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_diag_hint), fontSize = 13.sp, color = AppColors.Muted)
            BigOutlinedButton(stringResource(R.string.set_diag_open), onDiagnostics)
        }
    }
}

/** A number box that saves as soon as the text is a valid number. */
@Composable
private fun NumberField(label: String, initial: Double, modifier: Modifier, onValue: (Double) -> Unit) {
    var text by remember {
        mutableStateOf(if (initial == 0.0) "" else String.format(Locale.ROOT, "%s", trim(initial)))
    }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            text = v
            val n = v.replace(',', '.').toDoubleOrNull()
            if (n != null && n >= 0) onValue(n) else if (v.isEmpty()) onValue(0.0)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

private fun trim(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()

/** Whether the app may draw over others, checked again each time the person comes back to this screen. */
@Composable
private fun overlayAllowed(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = Settings.canDrawOverlays(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return allowed
}

internal fun askForOverlay(context: Context) {
    val page = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
    try {
        context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        // This firmware hides the page; the notification still appears without it.
        Toast.makeText(context, R.string.set_trip_end_no_page, Toast.LENGTH_LONG).show()
    }
}
