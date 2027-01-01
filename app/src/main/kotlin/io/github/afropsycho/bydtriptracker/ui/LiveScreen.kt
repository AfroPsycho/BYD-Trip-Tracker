// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.recorder.RecStatus
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import kotlinx.coroutines.delay

@Composable
fun LiveScreen(permissionGranted: Boolean, onRequestPermission: () -> Unit) {
    val context = LocalContext.current
    val live by RecorderState.live.collectAsStateWithLifecycle()
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    var trail by remember { mutableStateOf(DoubleArray(0) to DoubleArray(0)) }
    LaunchedEffect(Unit) {
        while (true) {
            trail = RecorderState.trail()
            delay(1000)
        }
    }

    val noPermission = !permissionGranted || live.status == RecStatus.NO_PERMISSION
    val gpsStale = live.lastFixUptimeMs == 0L || now - live.lastFixUptimeMs > 10_000
    val recording = live.status == RecStatus.RECORDING
    val elapsed = live.elapsedMs.coerceAtLeast(0)
    val used = Stats(electricWh = live.electricWh, regenWh = live.gainedWh)
    val avg = if (elapsed > 0) live.distanceM / 1000.0 / (elapsed / 3_600_000.0) else 0.0

    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                noPermission -> Chip(stringResource(R.string.status_no_permission), AppColors.Danger)
                live.status == RecStatus.STOPPED -> Chip(stringResource(R.string.status_stopped), AppColors.Danger)
                recording && gpsStale -> Chip(stringResource(R.string.status_recording_no_gps), AppColors.Warn)
                recording -> Chip(stringResource(R.string.status_recording), AppColors.Accent)
                gpsStale -> Chip(stringResource(R.string.status_no_gps), AppColors.Warn)
                else -> Chip(stringResource(R.string.status_waiting), AppColors.Speed)
            }

            StartWarnings()

            Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Fmt.num(live.speedKmh, 0), fontSize = 88.sp, fontWeight = FontWeight.Bold)
                Text("km/h", fontSize = 22.sp, modifier = Modifier.padding(bottom = 16.dp))
                live.gear?.let {
                    Text(
                        it, fontSize = 48.sp, fontWeight = FontWeight.Bold, color = AppColors.Accent,
                        modifier = Modifier.padding(start = 16.dp, bottom = 10.dp),
                    )
                }
            }

            if (live.vehicleData && !recording) CarSummary(Modifier.fillMaxWidth())

            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    Stat(stringResource(R.string.label_distance), Fmt.distance(live.distanceM), Modifier.weight(1f))
                    Stat(stringResource(R.string.label_time), Fmt.duration(elapsed), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()) {
                    Stat(stringResource(R.string.label_avg_speed), Fmt.speed(avg), Modifier.weight(1f))
                    Stat(stringResource(R.string.label_max_speed), Fmt.speed(live.maxSpeedKmh), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()) {
                    Stat(
                        stringResource(R.string.label_altitude),
                        live.altM?.let { Fmt.meters(it) } ?: Fmt.DASH,
                        Modifier.weight(1f),
                    )
                    Stat(
                        stringResource(R.string.label_gps_accuracy),
                        live.gpsAccuracyM?.let { "±" + Fmt.meters(it.toDouble()) } ?: Fmt.DASH,
                        Modifier.weight(1f),
                    )
                }
            }

            if (live.vehicleData) {
                Panel(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth()) {
                        Stat(stringResource(R.string.label_battery), Fmt.percent(live.batteryPct), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_range), Fmt.km(live.rangeKm), Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Stat(
                            stringResource(R.string.label_electric_spent),
                            Fmt.spent(used), Modifier.weight(1f),
                        )
                        Stat(stringResource(R.string.label_electric_gained), Fmt.gained(used), Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Stat(stringResource(R.string.label_electric_net), Fmt.net(used), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_fuel), Fmt.litres(live.fuelMl), Modifier.weight(1f))
                    }
                }
            }

            when {
                noPermission -> BigButton(stringResource(R.string.btn_grant_permission), onRequestPermission, Modifier.fillMaxWidth())
                live.status == RecStatus.STOPPED ->
                    BigButton(stringResource(R.string.btn_start_service), { RecordingService.start(context) }, Modifier.fillMaxWidth())
                recording -> BigButton(
                    stringResource(R.string.btn_finish_trip),
                    { RecordingService.start(context, RecordingService.ACTION_MANUAL_STOP) },
                    Modifier.fillMaxWidth(),
                    danger = true,
                )
                else -> BigOutlinedButton(
                    stringResource(R.string.btn_start_trip),
                    { RecordingService.start(context, RecordingService.ACTION_MANUAL_START) },
                    Modifier.fillMaxWidth(),
                )
            }

            Panel(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(if (live.vehicleData) R.string.source_vehicle else R.string.source_gps),
                    fontSize = 14.sp,
                )
                if (!live.vehicleData) {
                    Text(stringResource(R.string.hint_no_vehicle_data), fontSize = 13.sp, color = AppColors.Muted)
                }
            }
            Panel(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hint_background_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.hint_background_body), fontSize = 13.sp, color = AppColors.Muted)
            }
        }

        Box(Modifier.weight(1.3f).fillMaxHeight().clip(RoundedCornerShape(12.dp))) {
            LiveMap(
                lat = live.lat,
                lon = live.lon,
                headingDeg = live.headingDeg,
                trailLat = trail.first,
                trailLon = trail.second,
            )
        }
    }
}
