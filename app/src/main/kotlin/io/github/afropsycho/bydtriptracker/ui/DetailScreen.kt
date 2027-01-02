// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Cost
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.VideoSync
import io.github.afropsycho.bydtriptracker.data.MarkEntity
import io.github.afropsycho.bydtriptracker.core.maps.TileId
import io.github.afropsycho.bydtriptracker.maps.MapFiles
import io.github.afropsycho.bydtriptracker.maps.Streets
import io.github.afropsycho.bydtriptracker.video.EngineControl
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

private val RATES = listOf(1, 10, 60)
private const val NUMBERS_EVERY_NS = 120_000_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(repo: Repository, journeyId: Long, onFullScreen: (Boolean) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()

    var reload by remember { mutableIntStateOf(0) }
    val journey by produceState<JourneyItem?>(null, journeyId, reload) { value = repo.journey(journeyId) }
    val loaded by produceState<Timeline?>(null, journeyId, reload) {
        // The smoothed path is worked out here too, off the main thread.
        value = withContext(Dispatchers.Default) { repo.loadTimeline(journeyId).also { it.path } }
    }

    val prices = rememberPrices(repo)
    val book = rememberBook()

    val tl = loaded
    if (tl == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (tl.isEmpty) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.detail_no_data))
            BigOutlinedButton(stringResource(R.string.btn_back), onBack)
        }
        return
    }

    val axisLen = max(1L, tl.axisLengthMs)

    // What the cameras recorded on this trip, and what was marked.
    val files = remember { EngineControl.files(context) }
    var videoReload by remember { mutableIntStateOf(0) }
    val sync by produceState<VideoSync?>(null, tl, videoReload) {
        value = withContext(Dispatchers.IO) { files?.let { VideoSync(tl, it.clips()) } }
    }
    val marks by produceState(emptyList<MarkEntity>(), journeyId, reload) { value = repo.marks(journeyId) }
    val brakeLetter = stringResource(R.string.mark_brake_letter)
    val shockLetter = stringResource(R.string.mark_shock_letter)
    val markPins = remember(marks) {
        marks.map { it.tMs to when (it.kind) { Clip.Reason.BRAKE.name -> brakeLetter; Clip.Reason.SHOCK.name -> shockLetter; else -> "⚑" } }
    }
    var showVideo by remember { mutableStateOf(prefs.videoPicture) }
    var showMap by remember { mutableStateOf(prefs.videoMap) }
    val hasVideo = sync?.isEmpty == false

    // Where the car is, moved on every frame during playback; only the map reads it.
    val carAxis = remember(tl) { mutableDoubleStateOf(0.0) }
    // The same moment for the slider, charts and numbers, which need to change only a few times a second.
    var axisPos by remember(tl) { mutableLongStateOf(0L) }
    fun seek(axis: Long) {
        axisPos = axis
        carAxis.doubleValue = axis.toDouble()
    }
    var rangeMode by remember(tl) { mutableStateOf(false) }
    var rangeA by remember(tl) { mutableLongStateOf(axisLen / 4) }
    var rangeB by remember(tl) { mutableLongStateOf(axisLen * 3 / 4) }
    var playing by remember(tl) { mutableStateOf(false) }
    var rate by remember(tl) { mutableIntStateOf(10) }
    var showBreaks by remember(tl) { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteVideo by remember { mutableStateOf(false) }
    var confirmSplit by remember { mutableStateOf(false) }

    // The map over the whole screen. The cursor and the place on the map stay as they are.
    var full by remember(tl) { mutableStateOf(false) }
    var streetsLoaded by remember(tl) { mutableIntStateOf(0) }
    // Again at every change of the size: the map may have brought more of them by then.
    val streets by produceState<Array<String?>?>(null, tl, full, streetsLoaded) { value = withContext(Dispatchers.Default) { Streets(context).along(tl) } }
    BackHandler(enabled = full) { full = false }
    DisposableEffect(full) {
        onFullScreen(full)
        onDispose { onFullScreen(false) }
    }

    val cursor by remember(tl) { derivedStateOf { tl.indexAtAxis(axisPos) } }
    val rangeIdx = if (rangeMode) tl.indexAtAxis(rangeA)..tl.indexAtAxis(rangeB) else null

    LaunchedEffect(playing, rate, tl) {
        if (!playing) return@LaunchedEffect
        if (axisPos >= axisLen) seek(0)
        var last = withFrameNanos { it }
        var shown = last
        while (playing) {
            val t = withFrameNanos { it }
            // A frame that took very long (the app was in the background) does not skip ahead.
            val dtMs = min(250.0, (t - last) / 1_000_000.0)
            last = t
            val next = min(axisLen.toDouble(), carAxis.doubleValue + dtMs * rate)
            carAxis.doubleValue = next
            val done = next >= axisLen
            if (done || t - shown >= NUMBERS_EVERY_NS) {
                shown = t
                axisPos = next.toLong()
            }
            if (done) playing = false
        }
    }

    // Also when playback is paused between two updates of the numbers.
    LaunchedEffect(playing) { if (!playing) axisPos = carAxis.doubleValue.toLong() }

    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TripSummary(tl, journey, journey?.let { book.fromTo(it) }, if (full) ({ full = false }) else onBack)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---------- left: map, controls, slider, charts ----------
            Column(Modifier.weight(3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                val beside = full && hasVideo && showVideo
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!beside || showMap) Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp))) {
                    RouteMap(
                        timeline = tl,
                        axisMs = carAxis,
                        range = rangeIdx,
                        showBreaks = showBreaks,
                        video = sync?.covered ?: emptyList(),
                        marks = markPins,
                        onTapIndex = { idx -> seek(tl.axisMs[idx.coerceIn(0, tl.size - 1)]) },
                    )
                    DriveLabel(tl, streets, cursor, Modifier.align(Alignment.TopStart))
                }
                val s = sync
                if (beside && files != null && s != null) {
                    VideoPane(files, playing, rate, Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp))) { s.at(carAxis.doubleValue) }
                }
                }
                BigButton(
                    stringResource(if (full) R.string.map_small else R.string.map_full), { full = !full },
                    Modifier.align(Alignment.TopEnd).padding(10.dp),
                )
                }
                if (full) CursorBar(tl, cursor)

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton(
                        stringResource(if (playing) R.string.btn_pause else R.string.btn_play),
                        { playing = !playing },
                        Modifier.width(120.dp),
                    )
                    for (r in RATES) {
                        FilterChip(selected = rate == r, onClick = { rate = r }, label = { Text("${r}×") })
                    }
                    if (full && hasVideo) ViewChips(showMap, showVideo) { m, p ->
                        showMap = m
                        showVideo = p
                    }
                    Box(Modifier.weight(1f))
                    FilterChip(
                        selected = !rangeMode,
                        onClick = { rangeMode = false },
                        label = { Text(stringResource(R.string.mode_cursor)) },
                    )
                    FilterChip(
                        selected = rangeMode,
                        onClick = { rangeMode = true },
                        label = { Text(stringResource(R.string.mode_range)) },
                    )
                    if (tl.breaks.isNotEmpty()) {
                        Text(stringResource(R.string.show_breaks), fontSize = 13.sp, color = AppColors.Muted)
                        Switch(checked = showBreaks, onCheckedChange = { showBreaks = it })
                    }
                }

                if (rangeMode) {
                    RangeSlider(
                        value = rangeA.toFloat()..rangeB.toFloat(),
                        onValueChange = {
                            rangeA = it.start.toLong()
                            rangeB = it.endInclusive.toLong()
                        },
                        valueRange = 0f..axisLen.toFloat(),
                    )
                } else {
                    Slider(
                        value = axisPos.toFloat(),
                        onValueChange = {
                            playing = false
                            seek(it.toLong())
                        },
                        valueRange = 0f..axisLen.toFloat(),
                    )
                }

                val rangeAxis = if (rangeMode) rangeA..rangeB else null
                if (!full) Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val hasPower = tl.powerKw.any { !it.isNaN() }
                    val hasBattery = tl.batteryPct.any { !it.isNaN() }
                    val hasAlt = tl.alt.any { !it.isNaN() }
                    LineChart(
                        stringResource(R.string.chart_speed), Fmt.speed(tl.speedKmh[cursor]),
                        tl.axisMs, tl.speedKmh, axisLen, axisPos, rangeAxis, AppColors.Speed,
                        Modifier.weight(1f).fillMaxHeight(),
                    ) { seek(it) }
                    if (hasAlt) {
                        LineChart(
                            stringResource(R.string.chart_altitude), Fmt.meters(tl.alt[cursor]),
                            tl.axisMs, tl.alt, axisLen, axisPos, rangeAxis, AppColors.Altitude,
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { seek(it) }
                    }
                    if (hasPower) {
                        LineChart(
                            stringResource(R.string.chart_power), Fmt.kw(tl.powerKw[cursor].takeUnless { it.isNaN() }),
                            tl.axisMs, tl.powerKw, axisLen, axisPos, rangeAxis, AppColors.Power,
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { seek(it) }
                    }
                    if (hasBattery) {
                        LineChart(
                            stringResource(R.string.chart_battery), Fmt.percent(tl.batteryPct[cursor].takeUnless { it.isNaN() }),
                            tl.axisMs, tl.batteryPct, axisLen, axisPos, rangeAxis, AppColors.Battery,
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { seek(it) }
                    }
                    if (!hasAlt && !hasPower && !hasBattery) {
                        ChartPlaceholder(stringResource(R.string.chart_no_more), Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }

            // ---------- right: numbers and actions ----------
            if (!full) Column(
                Modifier.weight(2f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Panel(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.cursor_title), fontSize = 13.sp, color = AppColors.Muted)
                    Row(Modifier.fillMaxWidth()) {
                        Stat(stringResource(R.string.cursor_clock), Fmt.timeOfDay(tl.tMs[cursor]), Modifier.weight(1f), 22.sp)
                        Stat(stringResource(R.string.cursor_elapsed), Fmt.duration(tl.axisMs[cursor]), Modifier.weight(1f), 22.sp)
                        Stat(stringResource(R.string.cursor_driven), Fmt.distance(tl.distM[cursor]), Modifier.weight(1f), 22.sp)
                        Stat(
                            stringResource(R.string.label_altitude),
                            tl.alt[cursor].takeUnless { it.isNaN() }?.let { Fmt.meters(it) } ?: Fmt.DASH,
                            Modifier.weight(1f), 22.sp,
                        )
                    }
                    val br = tl.breakAfter(cursor)
                    if (br != null && showBreaks) {
                        Text(
                            stringResource(R.string.cursor_on_break, Fmt.minutes(br.durationMs), Fmt.distance(br.gapDistanceM)),
                            color = AppColors.Warn, fontSize = 14.sp,
                        )
                    }
                }

                StatsTable(tl, cursor, rangeIdx, prices.driving(tl.startMs), prices.fuel)

                journey?.let { ScorePanel(it) }

                if (tl.breaks.isNotEmpty()) {
                    Panel(Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.breaks_title, tl.breaks.size), fontWeight = FontWeight.SemiBold)
                        for ((n, b) in tl.breaks.withIndex()) {
                            Row(
                                Modifier.fillMaxWidth().clickable { seek(tl.axisMs[b.afterIndex]) }.padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("${n + 1}.", color = AppColors.Muted)
                                Column {
                                    Text(
                                        stringResource(R.string.break_line, Fmt.timeOfDay(b.startMs), Fmt.timeOfDay(b.endMs), Fmt.minutes(b.durationMs)),
                                        fontSize = 15.sp,
                                    )
                                    RefillLines(tl.refill(b), prefs.tank, prices.charging(b.startMs, tl.lat[b.afterIndex], tl.lon[b.afterIndex]), prices.fuel)
                                    if (b.gapDistanceM > 50) {
                                        Text(
                                            stringResource(R.string.break_moved, Fmt.distance(b.gapDistanceM)),
                                            fontSize = 12.sp, color = AppColors.Warn,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (marks.isNotEmpty()) {
                    Panel(Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.marks_title), fontWeight = FontWeight.SemiBold)
                        for (m in marks) {
                            val kind = Clip.Reason.values().firstOrNull { it.name == m.kind } ?: Clip.Reason.BUTTON
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    var i = tl.tMs.binarySearch(m.tMs)
                                    if (i < 0) i = (-i - 1).coerceAtMost(tl.size - 1)
                                    seek(tl.axisMs[i])
                                }.padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(Fmt.timeOfDay(m.tMs), color = AppColors.Muted)
                                Text(stringResource(reasonText(kind)) + (m.strength?.let { "  ${Fmt.num(it, 1)} m/s²" } ?: ""))
                            }
                        }
                    }
                }

                val recorded = sync?.used.orEmpty().filter { it.kind != Clip.Kind.FLAGGED && !it.sentry }
                if (hasVideo) {
                    Panel(Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.trip_video_title), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.trip_video_hint), fontSize = 13.sp, color = AppColors.Muted)
                        BigButton(stringResource(R.string.trip_video_watch), {
                            val s = sync
                            // Where there is no picture at the cursor, from the first one on.
                            if (s != null && s.at(carAxis.doubleValue) == null) s.covered.firstOrNull()?.let { seek(tl.axisMs[it.first]) }
                            showVideo = true
                            rate = 1
                            full = true
                            playing = true
                        }, Modifier.fillMaxWidth())
                        StreetsButton(tl, streetsLoaded) { streetsLoaded++ }
                        if (recorded.isNotEmpty()) {
                            val kept = recorded.all { it.kind == Clip.Kind.KEPT }
                            BigOutlinedButton(stringResource(if (kept) R.string.trip_video_unkeep else R.string.trip_video_keep), {
                                scope.launch {
                                    withContext(Dispatchers.IO) { files?.keep(recorded, !kept) }
                                    videoReload++
                                }
                            }, Modifier.fillMaxWidth())
                        }
                        val s = sync
                        if (files != null && s != null) ExportPanel(tl, s, files, if (rangeMode) rangeA else 0, if (rangeMode) rangeB else axisLen, rangeMode)
                    }
                }

                Panel(Modifier.fillMaxWidth()) {
                    if (journey?.isMerged == true) {
                        BigOutlinedButton(stringResource(R.string.btn_unmerge), { confirmSplit = true }, Modifier.fillMaxWidth())
                    }
                    BigButton(stringResource(R.string.btn_delete), { confirmDelete = true }, Modifier.fillMaxWidth(), danger = true)
                }
            }
        }
    }

    if (confirmSplit) {
        AlertDialog(
            onDismissRequest = { confirmSplit = false },
            title = { Text(stringResource(R.string.confirm_split)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSplit = false
                    scope.launch {
                        repo.unmerge(journeyId)
                        seek(0)
                        reload++
                        Toast.makeText(context, R.string.split_done, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.btn_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirmSplit = false }) { Text(stringResource(R.string.btn_no)) } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.delete_body))
                    if (hasVideo) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.delete_video_too), Modifier.weight(1f))
                        Switch(checked = deleteVideo, onCheckedChange = { deleteVideo = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        if (deleteVideo) withContext(Dispatchers.IO) { sync?.used?.let { files?.delete(it) } }
                        repo.delete(journeyId)
                        onBack()
                    }
                }) { Text(stringResource(R.string.btn_delete), color = AppColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.btn_cancel)) } },
        )
    }
}

/** One line across the whole screen with what matters most about the trip. */
@Composable
private fun TripSummary(tl: Timeline, journey: JourneyItem?, title: String?, onBack: () -> Unit) {
    val total = remember(tl) { tl.total() }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Panel).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BigOutlinedButton(stringResource(R.string.btn_back), onBack)
        Column(Modifier.weight(1.9f)) {
            Text(title ?: stringResource(R.string.summary_title), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                Fmt.date(tl.startMs) + "  " + Fmt.timeOfDay(tl.startMs) + " – " + Fmt.timeOfDay(tl.endMs) +
                    (journey?.let { if (it.isMerged) "  ·  " + stringResource(R.string.badge_parts, it.segments.size) else "" } ?: ""),
                fontSize = 13.sp, color = AppColors.Muted,
            )
            val driven = journey?.stats
            if (driven?.evKm != null || driven?.hevKm != null) {
                Text(stringResource(R.string.detail_ev_hev, Fmt.km(driven?.evKm), Fmt.km(driven?.hevKm)), fontSize = 13.sp, color = AppColors.Muted)
            }
        }
        Stat(stringResource(R.string.label_time), Fmt.duration(total.durationMs), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_distance), Fmt.distance(total.distanceM), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_avg_speed), Fmt.speed(total.avgSpeedKmh), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_max_speed), Fmt.speed(total.maxSpeedKmh), Modifier.weight(1f), 20.sp)
        Stat(
            stringResource(if (total.spentWh == null) R.string.label_electric_net else R.string.label_energy_split),
            Fmt.energy(total), Modifier.weight(2.1f), 20.sp,
        )
        Stat(stringResource(R.string.label_fuel), Fmt.litres(total.fuelMl), Modifier.weight(1f), 20.sp)
    }
}

/** Offers to load the road names of the parts of the trip the map has not shown yet. Nothing is loaded unasked. */
@Composable
private fun StreetsButton(tl: Timeline, loaded: Int, onLoaded: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val missing by produceState(emptyList<TileId>(), tl, loaded) { value = withContext(Dispatchers.IO) { Streets.missing(context, tl) } }
    if (missing.isEmpty()) return
    Text(stringResource(R.string.streets_missing), fontSize = 13.sp, color = AppColors.Muted)
    BigOutlinedButton(stringResource(if (busy) R.string.streets_loading else R.string.streets_get, Streets.megabytes(missing.size)), {
        if (!busy) {
            busy = true
            scope.launch {
                withContext(Dispatchers.IO) { for (t in missing) if (!MapFiles.fetchRoads(context, t.x, t.y)) break }
                busy = false
                onLoaded()
            }
        }
    }, Modifier.fillMaxWidth())
}

@Composable
private fun ScorePanel(j: JourneyItem) {
    val style = j.style ?: return
    val score = j.score ?: return
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.score_title), fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            Stat(stringResource(R.string.label_score), "$score / 100", Modifier.weight(1f), 20.sp)
            Stat(stringResource(R.string.label_brakes), style.brakes.toString(), Modifier.weight(1f), 20.sp)
            Stat(stringResource(R.string.label_launches), style.launches.toString(), Modifier.weight(1f), 20.sp)
        }
        Text(stringResource(R.string.score_hint), fontSize = 13.sp, color = AppColors.Muted)
    }
}

/** Everything known about the moment at the cursor, in one line below the large map. */
@Composable
private fun CursorBar(tl: Timeline, i: Int) {
    val before = remember(tl, i) { tl.before(i) }
    fun of(v: Double, show: (Double) -> String) = if (v.isNaN()) Fmt.DASH else show(v)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Panel).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Stat(stringResource(R.string.cursor_clock), Fmt.timeOfDay(tl.tMs[i]), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.cursor_elapsed), Fmt.duration(tl.axisMs[i]), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.cursor_driven), Fmt.distance(tl.distM[i]), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.chart_speed), Fmt.speed(tl.speedKmh[i]), Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_altitude), of(tl.alt[i]) { Fmt.meters(it) }, Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_battery), of(tl.batteryPct[i]) { Fmt.percent(it) }, Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.chart_power), of(tl.powerKw[i]) { Fmt.kw(it) }, Modifier.weight(1f), 20.sp)
        Stat(stringResource(R.string.label_electric_net), Fmt.net(before), Modifier.weight(1.2f), 20.sp)
        Stat(stringResource(R.string.label_fuel), Fmt.litres(before.fuelMl), Modifier.weight(1f), 20.sp)
    }
}

private class Row3(val label: String, val show: (Stats) -> String)

/**
 * The numbers, split at the cursor (before / after / whole) or by two handles (before / selected /
 * after / whole). Rows with nothing to show in any column, such as energy without car data, are left out.
 */
@Composable
private fun StatsTable(tl: Timeline, cursor: Int, range: IntRange?, elec: Double, fuel: Double) {
    val last = tl.size - 1
    val columns: List<Pair<String, Stats>> = if (range == null) {
        listOf(
            stringResource(R.string.col_before) to tl.before(cursor),
            stringResource(R.string.col_after) to tl.after(cursor),
            stringResource(R.string.col_total) to tl.total(),
        )
    } else {
        listOf(
            stringResource(R.string.col_range_before) to tl.stats(0, range.first),
            stringResource(R.string.col_range_selected) to tl.stats(range.first, range.last),
            stringResource(R.string.col_range_after) to tl.stats(range.last, last),
            stringResource(R.string.col_total) to tl.total(),
        )
    }
    val rows = listOf(
        Row3(stringResource(R.string.label_distance)) { Fmt.distance(it.distanceM) },
        Row3(stringResource(R.string.label_time)) { Fmt.duration(it.durationMs) },
        Row3(stringResource(R.string.label_avg_speed)) { Fmt.speed(it.avgSpeedKmh) },
        Row3(stringResource(R.string.label_ascent)) { Fmt.meters(it.ascentM) },
        Row3(stringResource(R.string.label_descent)) { Fmt.meters(it.descentM) },
        Row3(stringResource(R.string.label_electric_spent)) { Fmt.spent(it) },
        Row3(stringResource(R.string.label_electric_gained)) { Fmt.gained(it) },
        Row3(stringResource(R.string.label_electric_net)) { Fmt.net(it) },
        Row3(stringResource(R.string.label_fuel)) { Fmt.litres(it.fuelMl) },
        Row3(stringResource(R.string.label_range_from)) { Fmt.km(it.rangeFromKm) },
        Row3(stringResource(R.string.label_range_to)) { Fmt.km(it.rangeToKm) },
        Row3(stringResource(R.string.label_battery_from)) { Fmt.percent(it.batteryFromPct) },
        Row3(stringResource(R.string.label_battery_to)) { Fmt.percent(it.batteryToPct) },
        Row3(stringResource(R.string.label_kwh100)) { Fmt.kwhPer100(it.electricKwhPer100Km) },
        Row3(stringResource(R.string.label_l100)) { Fmt.litresPer100(it.fuelLPer100Km) },
        Row3(stringResource(R.string.label_max_power)) { Fmt.kw(it.maxPowerKw) },
        Row3(stringResource(R.string.label_cost)) { Fmt.money(Cost.of(it, elec, fuel)) },
    )

    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(112.dp))
            for ((title, _) in columns) {
                Text(title, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
        for (r in rows) {
            val cells = columns.map { r.show(it.second) }
            if (cells.all { it == Fmt.DASH }) continue
            Row(
                Modifier.fillMaxWidth().background(AppColors.Panel).padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(r.label, fontSize = 13.sp, color = AppColors.Muted, modifier = Modifier.width(112.dp))
                for ((k, c) in cells.withIndex()) {
                    Text(
                        c, fontSize = 14.sp,
                        fontWeight = if (k == cells.size - 1) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
