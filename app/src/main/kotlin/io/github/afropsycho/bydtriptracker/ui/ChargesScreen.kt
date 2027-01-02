// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Cost
import io.github.afropsycho.bydtriptracker.core.Refill
import io.github.afropsycho.bydtriptracker.core.Tank
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.recorder.RecStatus
import io.github.afropsycho.bydtriptracker.recorder.RecorderState

/** Every stop at which the car was charged or filled up, and what has come in since the last drive. */
@Composable
fun ChargesScreen(repo: Repository) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val stops by repo.refills.collectAsStateWithLifecycle(initialValue = emptyList())
    val last by repo.lastDrive.collectAsStateWithLifecycle(initialValue = null)
    val live by RecorderState.live.collectAsStateWithLifecycle()
    var chosen by remember { mutableIntStateOf(0) }
    val prices = rememberPrices(repo, chosen)

    @Composable
    fun lines(r: Refill, startMs: Long, lat: Double, lon: Double) {
        RefillLines(r, prefs.tank, prices.charging(startMs, lat, lon), prices.fuel)
        if (r.chargedPct == null) return
        val home = prices.atHome(startMs, lat, lon)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (h in listOf(true, false)) {
                FilterChip(
                    selected = home == h,
                    onClick = {
                        prefs.setChargedAtHome(startMs, h)
                        chosen++
                    },
                    label = { Text(stringResource(if (h) R.string.charge_home else R.string.charge_station)) },
                )
            }
        }
    }

    val now = last?.takeIf { live.status != RecStatus.RECORDING }?.let {
        Refill(it.batteryToPct, live.batteryPct, it.fuelToPct, live.fuelPct)
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.nav_charges), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.charges_hint), fontSize = 14.sp, color = AppColors.Muted)
        if (now != null && !now.isEmpty) {
            Panel(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.charges_now, last?.let { Fmt.dateTime(it.endMs) } ?: Fmt.DASH),
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                )
                last?.let { lines(now, it.endMs, it.endLat, it.endLon) }
            }
        }
        if (stops.isEmpty()) Text(stringResource(R.string.charges_empty), color = AppColors.Muted)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(stops) { s ->
                Panel(Modifier.fillMaxWidth()) {
                    Text(Fmt.date(s.startMs), fontSize = 14.sp, color = AppColors.Muted)
                    Text(
                        stringResource(R.string.break_line, Fmt.timeOfDay(s.startMs), Fmt.timeOfDay(s.endMs), Fmt.minutes(s.endMs - s.startMs)),
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    )
                    lines(s.refill, s.startMs, s.lat, s.lon)
                }
            }
        }
    }
}

/** Charge, fuel and their cost, one line each. Shows nothing when nothing was taken in. */
@Composable
fun RefillLines(refill: Refill, tank: Tank, kwhPrice: Double, litrePrice: Double) {
    refill.chargedWh(tank)?.let {
        Text(
            stringResource(R.string.refill_charge, Fmt.kwh(it), Fmt.percent(refill.batteryFromPct), Fmt.percent(refill.batteryToPct)),
            fontSize = 15.sp, color = AppColors.Accent,
        )
    }
    refill.fuelMl(tank)?.let {
        Text(stringResource(R.string.refill_fuel, Fmt.litresShort(it)), fontSize = 15.sp, color = AppColors.Accent)
    }
    Cost.of(refill, tank, kwhPrice, litrePrice)?.let {
        Text(stringResource(R.string.refill_cost, Fmt.money(it)), fontSize = 15.sp)
    }
}
