// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.CarInfo
import io.github.afropsycho.bydtriptracker.core.Parking
import io.github.afropsycho.bydtriptracker.core.Tyres
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.recorder.CarDesk
import io.github.afropsycho.bydtriptracker.vehicle.CarInfoState
import io.github.afropsycho.bydtriptracker.vehicle.VoltLog
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A short look at the car before setting off. */
@Composable
fun CarSummary(modifier: Modifier = Modifier) {
    val i by CarInfoState.info.collectAsStateWithLifecycle()
    Panel(modifier) {
        Text(stringResource(R.string.car_summary), fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            Stat("12 V", i.volts?.let { Fmt.num(it, 1) + " V" } ?: Fmt.DASH, Modifier.weight(1f), 20.sp)
            Stat(stringResource(R.string.label_battery), Fmt.percent(i.batteryPct), Modifier.weight(1f), 20.sp)
            Stat(stringResource(R.string.label_fuel), Fmt.percent(i.fuelPct), Modifier.weight(1f), 20.sp)
            Stat(stringResource(R.string.car_odometer), Fmt.km(i.odometerKm), Modifier.weight(1.2f), 20.sp)
        }
        val low = Tyres.suspicious(i)
        if (low.isNotEmpty()) {
            val names = stringArrayResource(R.array.car_wheels)
            Text(stringResource(R.string.car_tyre_warn, low.joinToString { names[it] }), color = AppColors.Danger)
        }
    }
}

@Composable
fun CarScreen(repo: Repository) {
    val context = LocalContext.current
    val i by CarInfoState.info.collectAsStateWithLifecycle()
    val journeys by repo.journeys.collectAsState(emptyList())
    val history by produceState(emptyList<Pair<Long, Double>>()) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                VoltLog.read(listOfNotNull(CarDesk.voltFile(context), EngineControl.files(context)?.volts), System.currentTimeMillis() - DAYS * 86_400_000L)
            }
            delay(60_000)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.nav_car), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.car_intro), fontSize = 13.sp, color = AppColors.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CarSummary(Modifier.fillMaxWidth())
                VoltPanel(history)
                ParkPanel(repo, history)
                UsePanel(i, journeys)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TyrePanel(i)
                Panel(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.car_charging), fontWeight = FontWeight.SemiBold)
                    val kw = i.chargeKw
                    if (kw != null && kw > 0) {
                        Row(Modifier.fillMaxWidth()) {
                            Stat(stringResource(R.string.chart_power), Fmt.num(kw, 1) + " kW", Modifier.weight(1f), 20.sp)
                            Stat(stringResource(R.string.car_charge_left), i.chargeLeftMin?.let { Fmt.minutes(it * 60_000L) } ?: Fmt.DASH, Modifier.weight(1f), 20.sp)
                        }
                    } else {
                        Text(stringResource(if (kw == null) R.string.car_not_told else R.string.car_not_charging), color = AppColors.Muted)
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.car_around), fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth()) {
                        Stat(stringResource(R.string.car_slope), i.slopePct?.let { "%" + Fmt.num(it, 0) + " (" + Fmt.num(i.slopeDegrees ?: 0.0, 0) + "°)" } ?: Fmt.DASH, Modifier.weight(1f), 20.sp)
                        Stat(stringResource(R.string.car_outside), i.outsideC?.let { Fmt.num(it, 0) + " °C" } ?: Fmt.DASH, Modifier.weight(1f), 20.sp)
                        Stat(stringResource(R.string.car_dust), (i.dustInside?.toString() ?: Fmt.DASH) + " / " + (i.dustOutside?.toString() ?: Fmt.DASH), Modifier.weight(1f), 20.sp)
                    }
                    Row(Modifier.fillMaxWidth()) {
                        val locked = i.locked
                        Stat(
                            stringResource(R.string.car_lock), if (locked == null) Fmt.DASH else stringResource(if (locked) R.string.car_locked else R.string.car_unlocked),
                            Modifier.weight(1f), 20.sp,
                        )
                        Stat(stringResource(R.string.car_radar), if (i.radarCm.isEmpty()) Fmt.DASH else i.radarCm.joinToString(" ") { if (it in 1..149) "$it" else "·" }, Modifier.weight(2f), 20.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TyrePanel(i: CarInfo) = Panel(Modifier.fillMaxWidth()) {
    val names = stringArrayResource(R.array.car_wheels)
    val low = Tyres.suspicious(i)
    Text(stringResource(R.string.car_tyres), fontWeight = FontWeight.SemiBold)
    if (i.tyres.all { it == null }) {
        Text(stringResource(R.string.car_not_told), color = AppColors.Muted)
    } else {
        for (row in listOf(0..1, 2..3)) Row(Modifier.fillMaxWidth()) {
            for (w in row) {
                val kpa = i.tyres.getOrNull(w)
                Stat(
                    names[w], kpa?.let { Fmt.num(it / 100, 2) + " bar  (" + Fmt.num(it / 6.895, 0) + " psi)" } ?: Fmt.DASH, Modifier.weight(1f), 20.sp,
                    if (w in low) AppColors.Danger else androidx.compose.ui.graphics.Color.Unspecified,
                )
            }
        }
    }
    if (low.isNotEmpty()) Text(stringResource(R.string.car_tyre_warn, low.joinToString { names[it] }), color = AppColors.Danger)
}

/** The car's own averages beside those of the app, over the same distance. */
@Composable
private fun UsePanel(i: CarInfo, journeys: List<JourneyItem>) = Panel(Modifier.fillMaxWidth()) {
    val done = remember(journeys) { journeys.filter { !it.isOpen } }
    val last = done.firstOrNull()?.stats?.electricKwhPer100Km
    val fifty = remember(done) {
        var km = 0.0
        var wh = 0.0
        for (j in done) {
            val s = j.stats
            val e = s.electricWh ?: continue
            km += s.distanceM / 1000
            wh += e
            if (km >= 50) break
        }
        if (km >= 50) wh / km / 10 else null
    }
    Text(stringResource(R.string.car_use), fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.car_use_hint), fontSize = 13.sp, color = AppColors.Muted)
    for ((label, car, own) in listOf(Triple(R.string.car_use_last, i.lastDriveKwh100, last), Triple(R.string.car_use_50, i.last50KmKwh100, fifty))) {
        Text(stringResource(label), fontSize = 14.sp)
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.car_says), Fmt.kwhPer100(car), Modifier.weight(1f), 18.sp)
            Stat(stringResource(R.string.app_says), Fmt.kwhPer100(own), Modifier.weight(1f), 18.sp)
        }
    }
}

/** What the battery loses while the car stands, with sentry and without. */
@Composable
private fun ParkPanel(repo: Repository, volts: List<Pair<Long, Double>>) = Panel(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    val parks by repo.parkings.collectAsState(emptyList())
    val kwh = remember { Prefs(context).batteryKwh.toDouble() }
    fun rate(list: List<Parking>): String {
        val p = Parking.lostPctPerHour(list.filter { it.hours >= 1 }) ?: return Fmt.DASH
        return "%" + Fmt.num(p, 1) + "  (" + Fmt.num(p / 100 * kwh * 1000, 0) + " W)"
    }
    // The reading closest to the moment, if there is one within a quarter of an hour.
    fun volt(ms: Long) = volts.minByOrNull { kotlin.math.abs(it.first - ms) }?.takeIf { kotlin.math.abs(it.first - ms) < 900_000 }?.let { Fmt.num(it.second, 1) } ?: Fmt.DASH
    Text(stringResource(R.string.park_title), fontWeight = FontWeight.SemiBold)
    if (parks.isEmpty()) {
        Text(stringResource(R.string.park_none), color = AppColors.Muted)
        return@Panel
    }
    Text(stringResource(R.string.park_hint), fontSize = 13.sp, color = AppColors.Muted)
    Row(Modifier.fillMaxWidth()) {
        Stat(stringResource(R.string.park_sentry), rate(parks.filter { it.sentry == true }), Modifier.weight(1f), 18.sp)
        Stat(stringResource(R.string.park_plain), rate(parks.filter { it.sentry == false }), Modifier.weight(1f), 18.sp)
    }
    for (p in parks.take(6)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1.5f)) {
                Text(Fmt.dateTime(p.startMs), fontSize = 14.sp)
                val watched = when (p.sentry) { true -> R.string.park_sentry; false -> R.string.park_plain; null -> null }
                Text(Fmt.minutes(p.endMs - p.startMs) + (watched?.let { "  ·  " + stringResource(it) } ?: ""), fontSize = 13.sp, color = AppColors.Muted)
            }
            Text(Fmt.percent(p.fromPct) + " → " + Fmt.percent(p.toPct), fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("12 V: " + volt(p.startMs) + " → " + volt(p.endMs), fontSize = 14.sp, modifier = Modifier.weight(1.2f))
        }
    }
}

private const val DAYS = 14

@Composable
private fun VoltPanel(history: List<Pair<Long, Double>>) = Panel(Modifier.fillMaxWidth()) {
    Text(stringResource(R.string.car_volts, DAYS), fontWeight = FontWeight.SemiBold)
    if (history.size < 2) {
        Text(stringResource(R.string.car_volts_none), color = AppColors.Muted)
        return@Panel
    }
    val low = history.minOf { it.second }
    val high = history.maxOf { it.second }
    Text(stringResource(R.string.car_volts_range, Fmt.num(low, 1), Fmt.num(high, 1)), fontSize = 13.sp, color = AppColors.Muted)
    val line = AppColors.Battery
    val guard = AppColors.Muted
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val from = history.first().first
        val span = (history.last().first - from).coerceAtLeast(1)
        val bottom = minOf(low, 12.0) - 0.1
        val top = maxOf(high, 14.0) + 0.1
        fun y(v: Double) = ((top - v) / (top - bottom) * size.height).toFloat()
        // Sentry stops below this.
        drawLine(guard, Offset(0f, y(12.8)), Offset(size.width, y(12.8)), 1f)
        val p = Path()
        var last = 0L
        for ((t, v) in history) {
            val x = ((t - from).toDouble() / span * size.width).toFloat()
            // While nobody measured, nothing is drawn.
            if (last == 0L || t - last > 1_800_000) p.moveTo(x, y(v)) else p.lineTo(x, y(v))
            last = t
        }
        drawPath(p, line, style = Stroke(3f))
    }
}
