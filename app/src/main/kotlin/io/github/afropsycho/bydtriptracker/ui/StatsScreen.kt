// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.DriveStyle
import io.github.afropsycho.bydtriptracker.core.Span
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.core.Thrift
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One bar for each day, week or month. */
private fun Span.count(): Int = when (this) { Span.DAY -> 14; Span.WEEK, Span.MONTH -> 12 }

private fun Span.label(): Int = when (this) { Span.DAY -> R.string.span_day; Span.WEEK -> R.string.span_week; Span.MONTH -> R.string.span_month }

@Composable
fun StatsScreen(repo: Repository, onOpen: (Long) -> Unit) {
    val all by repo.journeys.collectAsStateWithLifecycle(initialValue = emptyList())
    val done = remember(all) { all.filter { !it.isOpen } }
    val prices = rememberPrices(repo)
    var span by rememberSaveable { mutableStateOf(Span.DAY) }
    val starts = remember(span, done) { span.last(span.count(), System.currentTimeMillis()) }
    var picked by remember(span) { mutableIntStateOf(span.count() - 1) }
    val parts = remember(starts, done) {
        starts.mapIndexed { i, from -> done.filter { it.startMs >= from && (i == starts.size - 1 || it.startMs < starts[i + 1]) } }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.nav_stats), fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            for (s in Span.entries) FilterChip(selected = span == s, onClick = { span = s }, label = { Text(stringResource(s.label()), fontSize = 17.sp) })
        }
        if (done.isEmpty()) {
            Text(stringResource(R.string.trips_empty), color = AppColors.Muted)
            return@Column
        }
        Bars(parts.map { p -> p.sumOf { it.stats.distanceM } }, starts.map { spanName(span, it, short = true) }, picked) { picked = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PeriodPanel(spanName(span, starts[picked], short = false), parts[picked], prices, Modifier.weight(1f))
            PeriodPanel(stringResource(R.string.period_all), done, prices, Modifier.weight(1f))
        }

        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.records_title), fontWeight = FontWeight.SemiBold)
            Record(stringResource(R.string.record_longest), done.maxByOrNull { it.stats.distanceM }, { Fmt.distance(it.distanceM) }, onOpen)
            Record(stringResource(R.string.record_fastest), done.maxByOrNull { it.stats.maxSpeedKmh }, { Fmt.speed(it.maxSpeedKmh) }, onOpen)
            Record(stringResource(R.string.record_climb), done.maxByOrNull { it.stats.ascentM }, { Fmt.meters(it.ascentM) }, onOpen)
            Record(stringResource(R.string.record_duration), done.maxByOrNull { it.stats.durationMs }, { Fmt.duration(it.durationMs) }, onOpen)
            val thrifty = done.filter { Thrift.kwhPer100(it.stats) != null }.minByOrNull { Thrift.kwhPer100(it.stats) ?: Double.MAX_VALUE }
            Record(stringResource(R.string.record_thrifty), thrifty, { Fmt.kwhPer100(it.electricKwhPer100Km) + "  +  " + Fmt.litresPer100(it.fuelLPer100Km) }, onOpen)
            if (thrifty != null) Text(stringResource(R.string.record_thrifty_hint), fontSize = 13.sp, color = AppColors.Muted)
        }
    }
}

private fun spanName(span: Span, startMs: Long, short: Boolean): String {
    fun f(pattern: String, ms: Long = startMs) = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
    return when (span) {
        Span.DAY -> f(if (short) "d" else "d MMMM EEEE")
        Span.WEEK -> if (short) f("d.M") else f("d MMM") + " – " + f("d MMM", Span.DAY.startOf(startMs + 6 * 86_400_000L + 43_200_000L))
        Span.MONTH -> f(if (short) "MMM" else "LLLL yyyy")
    }
}

/** Kilometres of each span as bars; a touch picks one. */
@Composable
private fun Bars(metres: List<Double>, names: List<String>, picked: Int, onPick: (Int) -> Unit) {
    val most = (metres.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.bars_title), fontSize = 13.sp, color = AppColors.Muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((i, m) in metres.withIndex()) {
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(if (i == picked) AppColors.PanelHigh else AppColors.Panel).clickable { onPick(i) }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(if (m < 50) "" else Fmt.num(m / 1000, if (m < 10_000) 1 else 0), fontSize = 13.sp, maxLines = 1)
                    Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.BottomCenter) {
                        if (m > 0) {
                            Box(
                                Modifier.fillMaxWidth(0.7f).fillMaxHeight((m / most).toFloat().coerceAtLeast(0.02f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(AppColors.Accent.copy(alpha = if (i == picked) 1f else 0.55f)),
                            )
                        }
                    }
                    Text(names[i], fontSize = 13.sp, color = AppColors.Muted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PeriodPanel(title: String, items: List<JourneyItem>, prices: Prices, modifier: Modifier) {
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
        val rated = items.filter { it.style != null }
        val style = rated.mapNotNull { it.style }.fold(DriveStyle(0, 0)) { a, b -> a + b }
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.label_score), style.score(rated.sumOf { it.stats.distanceM })?.toString() ?: Fmt.DASH, Modifier.weight(1f))
            Stat(stringResource(R.string.label_brakes_launches), if (rated.isEmpty()) Fmt.DASH else "${style.brakes} / ${style.launches}", Modifier.weight(1f))
        }
        if (total.electricWh != null || total.fuelMl != null) {
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_electric_spent), Fmt.spent(total), Modifier.weight(1f), 20.sp)
                Stat(stringResource(R.string.label_electric_gained), Fmt.gained(total), Modifier.weight(1f), 20.sp)
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_electric_net), Fmt.net(total), Modifier.weight(1f))
                Stat(stringResource(R.string.label_fuel), Fmt.litres(total.fuelMl), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(stringResource(R.string.label_kwh100), Fmt.kwhPer100(total.electricKwhPer100Km), Modifier.weight(1f), 20.sp)
                Stat(stringResource(R.string.label_l100), Fmt.litresPer100(total.fuelLPer100Km), Modifier.weight(1f), 20.sp)
            }
            Stat(stringResource(R.string.label_cost), Fmt.money(items.mapNotNull { prices.of(it) }.takeIf { it.isNotEmpty() }?.sum()))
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
