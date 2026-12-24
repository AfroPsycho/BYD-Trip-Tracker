// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import androidx.compose.runtime.remember

private const val DAY_MS = 24 * 3_600_000L

@Composable
fun StatsScreen(repo: Repository, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val all by repo.journeys.collectAsStateWithLifecycle(initialValue = emptyList())
    val done = all.filter { !it.isOpen }
    val now = System.currentTimeMillis()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.nav_stats), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (done.isEmpty()) {
            Text(stringResource(R.string.trips_empty), color = AppColors.Muted)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PeriodPanel(stringResource(R.string.period_30d), done.filter { it.startMs >= now - 30 * DAY_MS }, prefs, Modifier.weight(1f))
            PeriodPanel(stringResource(R.string.period_all), done, prefs, Modifier.weight(1f))
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.records_title), fontWeight = FontWeight.SemiBold)
            Record(stringResource(R.string.record_longest), done.maxByOrNull { it.stats.distanceM }, { Fmt.distance(it.distanceM) }, onOpen)
            Record(stringResource(R.string.record_fastest), done.maxByOrNull { it.stats.maxSpeedKmh }, { Fmt.speed(it.maxSpeedKmh) }, onOpen)
            Record(stringResource(R.string.record_climb), done.maxByOrNull { it.stats.ascentM }, { Fmt.meters(it.ascentM) }, onOpen)
            Record(stringResource(R.string.record_duration), done.maxByOrNull { it.stats.durationMs }, { Fmt.duration(it.durationMs) }, onOpen)
        }
    }
}

@Composable
private fun PeriodPanel(title: String, items: List<JourneyItem>, prefs: Prefs, modifier: Modifier) {
    val total = items.map { it.stats }.fold(Stats()) { a, b -> a + b }
    Panel(modifier) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.label_trips), items.size.toString(), Modifier.weight(1f))
            Stat(stringResource(R.string.label_distance), Fmt.distance(total.distanceM), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.label_time), Fmt.duration(total.durationMs), Modifier.weight(1f))
            Stat(stringResource(R.string.label_avg_speed), Fmt.speed(total.avgSpeedKmh), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.label_ascent), Fmt.meters(total.ascentM), Modifier.weight(1f))
            Stat(stringResource(R.string.label_max_speed), Fmt.speed(total.maxSpeedKmh), Modifier.weight(1f))
        }
        if (total.electricWh != null || total.fuelMl != null) {
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_electric_spent), Fmt.kwh(total.spentWh), Modifier.weight(1f), 20.sp)
                Stat(stringResource(R.string.label_electric_gained), Fmt.kwh(total.regenWh), Modifier.weight(1f), 20.sp)
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_electric_net), Fmt.kwh(total.electricWh), Modifier.weight(1f))
                Stat(stringResource(R.string.label_fuel), Fmt.litres(total.fuelMl), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_kwh100), Fmt.kwhPer100(total.electricKwhPer100Km), Modifier.weight(1f), 20.sp)
                Stat(stringResource(R.string.label_l100), Fmt.litresPer100(total.fuelLPer100Km), Modifier.weight(1f), 20.sp)
            }
            Stat(stringResource(R.string.label_cost), Fmt.money(Cost.of(total, prefs.electricPrice.toDouble(), prefs.fuelPrice.toDouble())))
        }
    }
}

@Composable
private fun Record(label: String, item: JourneyItem?, value: (Stats) -> String, onOpen: (Long) -> Unit) {
    if (item == null) return
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(item.id) }.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = AppColors.Muted, modifier = Modifier.weight(1.2f))
        Text(value(item.stats), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(Fmt.dateTime(item.startMs), fontSize = 13.sp, color = AppColors.Muted, modifier = Modifier.weight(1.4f))
    }
}
