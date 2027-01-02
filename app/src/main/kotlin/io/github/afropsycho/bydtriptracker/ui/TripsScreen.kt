// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Merge
import io.github.afropsycho.bydtriptracker.core.MergeWarning
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TripsScreen(repo: Repository, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val journeys by repo.journeys.collectAsStateWithLifecycle(initialValue = emptyList())

    val book = rememberBook()

    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var dismissed by remember { mutableStateOf(prefs.dismissedMerges) }
    var pendingMerge by remember { mutableStateOf<Pair<List<JourneyItem>, Set<MergeWarning>>?>(null) }

    val suggestions = remember(journeys, prefs.mergeGapHours, prefs.mergeDistanceM) {
        Merge.suggest(
            journeys.filter { !it.isOpen }.map { it.brief },
            maxGapMs = prefs.mergeGapHours * 3_600_000L,
            maxDistanceM = prefs.mergeDistanceM.toDouble(),
        )
    }.filter { Prefs.mergeKey(it.firstId, it.secondId) !in dismissed }

    fun requestMerge(ids: Set<Long>) {
        val items = journeys.filter { it.id in ids && !it.isOpen }
        if (items.size < 2) return
        val warnings = Merge.warningsFor(items.map { it.brief })
        pendingMerge = items to warnings
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.nav_trips), fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (selecting) {
                BigOutlinedButton(stringResource(R.string.btn_cancel), { selecting = false; selected = emptySet() })
                BigButton(
                    stringResource(R.string.btn_merge_n, selected.size),
                    { requestMerge(selected) },
                    Modifier.padding(start = 8.dp),
                )
            } else {
                BigOutlinedButton(stringResource(R.string.btn_select), { selecting = true })
            }
        }

        if (selecting) Text(stringResource(R.string.hint_select_to_merge), color = AppColors.Muted, fontSize = 14.sp)

        suggestions.firstOrNull()?.let { s ->
            val a = journeys.firstOrNull { it.id == s.firstId }
            val b = journeys.firstOrNull { it.id == s.secondId }
            if (a != null && b != null && !selecting) {
                Panel(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.merge_suggestion_title), fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(
                            R.string.merge_suggestion_body,
                            Fmt.timeOfDay(a.startMs), Fmt.timeOfDay(a.endMs),
                            Fmt.timeOfDay(b.startMs), Fmt.timeOfDay(b.endMs),
                            Fmt.minutes(s.gapMs),
                        ),
                        fontSize = 14.sp, color = AppColors.Muted,
                    )
                    if (suggestions.size > 1) {
                        Text(stringResource(R.string.merge_suggestion_more, suggestions.size - 1), fontSize = 13.sp, color = AppColors.Muted)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BigButton(stringResource(R.string.btn_merge), { requestMerge(setOf(a.id, b.id)) })
                        BigOutlinedButton(stringResource(R.string.btn_dismiss), {
                            prefs.dismissMerge(s.firstId, s.secondId)
                            dismissed = prefs.dismissedMerges
                        })
                    }
                }
            }
        }

        if (journeys.isEmpty()) {
            Text(stringResource(R.string.trips_empty), color = AppColors.Muted, modifier = Modifier.padding(top = 24.dp))
        }

        val days = journeys.groupBy { Fmt.dayStart(it.startMs) }.toSortedMap(compareByDescending<Long> { it })
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((day, dayItems) in days) {
                item(key = "day$day") {
                    Text(Fmt.date(day), fontSize = 15.sp, color = AppColors.Muted, modifier = Modifier.padding(top = 8.dp))
                }
                items(dayItems, key = { it.id }) { j ->
                    val stats = j.stats
                    val isSel = j.id in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSel) AppColors.PanelHigh else AppColors.Panel)
                            .combinedClickable(
                                onClick = {
                                    if (selecting) {
                                        if (!j.isOpen) selected = if (isSel) selected - j.id else selected + j.id
                                    } else {
                                        onOpen(j.id)
                                    }
                                },
                                onLongClick = {
                                    if (!j.isOpen) {
                                        selecting = true
                                        selected = selected + j.id
                                    }
                                },
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selecting) Checkbox(checked = isSel, onCheckedChange = null)
                        Column(Modifier.weight(2f)) {
                            Text(
                                Fmt.timeOfDay(j.startMs) + " – " + Fmt.timeOfDay(j.endMs),
                                fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                            )
                            book.fromTo(j)?.let { Text(it, fontSize = 15.sp, color = AppColors.Accent, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (j.isMerged) Chip(stringResource(R.string.badge_parts, j.segments.size), AppColors.Speed)
                                if (j.isOpen) Chip(stringResource(R.string.badge_recording), AppColors.Accent)
                            }
                        }
                        Stat(stringResource(R.string.label_distance), Fmt.distance(stats.distanceM), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_time), Fmt.duration(stats.durationMs), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_avg_speed), Fmt.speed(stats.avgSpeedKmh), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_max_speed), Fmt.speed(stats.maxSpeedKmh), Modifier.weight(1f))
                        Stat(stringResource(R.string.label_score), j.score?.toString() ?: Fmt.DASH, Modifier.weight(0.6f))
                    }
                }
            }
        }
    }

    pendingMerge?.let { (items, warnings) ->
        AlertDialog(
            onDismissRequest = { pendingMerge = null },
            title = { Text(stringResource(R.string.confirm_merge)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (w in warnings) {
                        Text(
                            stringResource(
                                when (w) {
                                    MergeWarning.GAP_OVER_24H -> R.string.merge_warn_gap
                                    MergeWarning.FAR_APART -> R.string.merge_warn_far
                                    MergeWarning.OVERLAP -> R.string.merge_warn_overlap
                                },
                            ),
                        )
                    }
                    Text(stringResource(R.string.merge_warn_undo), color = AppColors.Muted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.merge(items)
                        Toast.makeText(context, R.string.merge_done, Toast.LENGTH_LONG).show()
                    }
                    pendingMerge = null
                    selecting = false
                    selected = emptySet()
                }) { Text(stringResource(R.string.btn_yes)) }
            },
            dismissButton = { TextButton(onClick = { pendingMerge = null }) { Text(stringResource(R.string.btn_no)) } },
        )
    }
}
