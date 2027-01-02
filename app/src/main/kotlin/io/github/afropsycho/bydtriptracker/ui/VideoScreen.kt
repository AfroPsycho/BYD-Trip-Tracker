// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.Sensitivity
import io.github.afropsycho.bydtriptracker.core.video.VideoGroup
import io.github.afropsycho.bydtriptracker.core.video.VideoSync
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.maps.Streets
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import io.github.afropsycho.bydtriptracker.video.AdbState
import io.github.afropsycho.bydtriptracker.video.Covers
import io.github.afropsycho.bydtriptracker.video.Engine
import io.github.afropsycho.bydtriptracker.video.EngineConfig
import io.github.afropsycho.bydtriptracker.video.EngineControl
import io.github.afropsycho.bydtriptracker.video.EngineMode
import io.github.afropsycho.bydtriptracker.video.EngineStatus
import io.github.afropsycho.bydtriptracker.video.VideoFiles
import io.github.afropsycho.bydtriptracker.video.WebPassword
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.min

internal fun reasonText(r: Clip.Reason): Int = when (r) {
    Clip.Reason.BRAKE -> R.string.mark_brake
    Clip.Reason.SHOCK, Clip.Reason.KNOCK -> R.string.mark_shock
    Clip.Reason.MOTION -> R.string.mark_motion
    else -> R.string.mark_button
}

/** The recordings, the cameras live, and everything about dashcam and sentry. */
@Composable
fun VideoScreen() {
    val context = LocalContext.current
    val files = remember { EngineControl.files(context) }
    if (files == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.video_no_storage)) }
        return
    }
    val status by produceState<EngineStatus?>(null) {
        while (true) {
            value = withContext(Dispatchers.IO) { files.readStatus() }?.takeIf { it.host.isNotEmpty() && SystemClock.elapsedRealtime() - it.atUp in 0..15_000 }
            delay(1_000)
        }
    }
    var reload by remember { mutableStateOf(0) }
    val groups by produceState<List<VideoGroup>?>(null, reload, status?.flagged, status?.usedBytes) { value = withContext(Dispatchers.IO) { VideoGroup.of(files.clips()) } }
    var open by remember { mutableStateOf<VideoGroup?>(null) }
    var live by remember { mutableStateOf(false) }
    var sentry by remember { mutableStateOf(false) }
    val covers = remember(files) { Covers(context, files) }
    LaunchedEffect(groups) { groups?.let { g -> covers.tidy(g.flatMap { it.clips }) } }
    val scope = rememberCoroutineScope()

    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shown = open
            if (live || shown != null) Box(Modifier.weight(1.4f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                when {
                    live -> LivePicture(files)
                    shown != null -> GroupPlayer(files, shown)
                    else -> Text(stringResource(R.string.video_pick), color = AppColors.Muted)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigOutlinedButton(stringResource(if (live) R.string.video_live_off else R.string.video_live), {
                    live = !live
                    open = null
                })
                BigButton(stringResource(R.string.video_flag_now), { RecordingService.start(context, RecordingService.ACTION_FLAG) })
                if (shown != null) {
                    val kept = shown.clips.all { it.kind == Clip.Kind.KEPT }
                    if (kept || shown.clips.any { it.passing }) {
                        BigOutlinedButton(stringResource(if (kept) R.string.trip_video_unkeep else R.string.video_keep), {
                            open = null
                            scope.launch {
                                withContext(Dispatchers.IO) { files.keep(shown.clips, !kept) }
                                reload++
                            }
                        })
                    }
                    BigOutlinedButton(stringResource(R.string.btn_delete), {
                        open = null
                        scope.launch {
                            withContext(Dispatchers.IO) { files.delete(shown.clips) }
                            reload++
                        }
                    })
                    CopyPanel(files, shown.clips)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (t in listOf(false, true)) {
                    val n = groups?.count { it.clips.first().sentry == t } ?: 0
                    FilterChip(
                        selected = sentry == t, onClick = { sentry = t },
                        label = { Text(stringResource(if (t) R.string.video_tab_sentry else R.string.video_tab_drives) + " ($n)", fontSize = 17.sp) },
                    )
                }
            }
            val list = groups?.filter { it.clips.first().sentry == sentry }
            if (list != null && list.isEmpty()) Text(stringResource(if (sentry) R.string.video_empty_sentry else R.string.video_empty), color = AppColors.Muted)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list ?: emptyList(), key = { it.clips.first().name }) { g ->
                    val c = g.clips.first()
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (g.clips == shown?.clips) AppColors.PanelHigh else AppColors.Panel)
                            .clickable {
                                live = false
                                open = g
                            }.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(covers, c)
                        Column(Modifier.weight(1f)) {
                            Text(Fmt.dateTime(g.startMs), fontSize = 17.sp)
                            Text(Fmt.duration(g.durationMs), color = AppColors.Muted)
                        }
                        when (c.kind) {
                            Clip.Kind.FLAGGED -> Text("⚑ " + stringResource(reasonText(c.reason)), color = AppColors.Warn)
                            Clip.Kind.KEPT -> Text(stringResource(R.string.video_kept), color = AppColors.Accent)
                            Clip.Kind.DRIVE -> Text(stringResource(R.string.video_drive), color = AppColors.Muted)
                        }
                    }
                }
            }
        }
        VideoSettings(files, status, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun Cover(covers: Covers, c: Clip) {
    val picture by produceState<ImageBitmap?>(null, c) { value = covers.of(c)?.let { withContext(Dispatchers.Default) { Flatten.of(it) } }?.asImageBitmap() }
    Box(Modifier.size(144.dp, 108.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
        picture?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

@Composable
private fun LivePicture(files: VideoFiles) {
    val picture by produceState<ImageBitmap?>(null) {
        var last = 0L
        while (true) {
            withContext(Dispatchers.IO) {
                files.wantLook()
                val at = files.live.lastModified()
                if (at != last && System.currentTimeMillis() - at < 15_000) {
                    last = at
                    try {
                        BitmapFactory.decodeFile(files.live.path)?.let { value = Flatten.of(it).asImageBitmap() }
                    } catch (_: IOException) {
                    }
                }
            }
            delay(500)
        }
    }
    val p = picture
    if (p == null) Text(stringResource(R.string.video_live_wait), color = AppColors.Muted) else Image(p, null, Modifier.fillMaxSize())
}

/** Plays slices one after the other as if they were one video. */
@Composable
private fun GroupPlayer(files: VideoFiles, g: VideoGroup) {
    val total = g.durationMs.toDouble()
    val at = remember(g) { mutableDoubleStateOf(0.0) }
    var playing by remember(g) { mutableStateOf(true) }
    var rate by remember { mutableStateOf(1) }
    LaunchedEffect(g, playing, rate) {
        if (!playing) return@LaunchedEffect
        if (at.doubleValue >= total) at.doubleValue = 0.0
        var last = withFrameNanos { it }
        while (true) {
            val t = withFrameNanos { it }
            at.doubleValue = min(total, at.doubleValue + min(250.0, (t - last) / 1e6) * rate)
            last = t
            if (at.doubleValue >= total) {
                playing = false
                break
            }
        }
    }
    fun spot(): VideoSync.Spot? {
        var left = at.doubleValue.toLong()
        for (c in g.clips) {
            if (left < c.durationMs) return VideoSync.Spot(c, left)
            left -= c.durationMs
        }
        return g.clips.lastOrNull()?.let { VideoSync.Spot(it, (it.durationMs - 100).coerceAtLeast(0)) }
    }
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var showMap by remember { mutableStateOf(prefs.videoMap) }
    var showPicture by remember { mutableStateOf(prefs.videoPicture) }
    // The trip that was being driven meanwhile. Sentry clips have none.
    val trip by produceState<Pair<Timeline, Array<String?>>?>(null, g) {
        value = null
        if (g.clips.first().sentry) return@produceState
        value = withContext(Dispatchers.Default) {
            val repo = Repository(context)
            val end = g.startMs + g.durationMs
            repo.journeys.first().firstOrNull { j -> j.segments.any { it.startMs < end && it.endMs > g.startMs } }
                ?.let { repo.loadTimeline(it.id) }?.takeIf { t -> !t.isEmpty && g.clips.any { VideoSync.axisOf(t, it, 0) != null || VideoSync.axisOf(t, it, it.durationMs) != null } }
                ?.also { it.path }?.let { it to Streets(context).along(it) }
        }
    }
    val axis = remember(g) { mutableDoubleStateOf(0.0) }
    LaunchedEffect(trip) {
        val t = trip?.first ?: return@LaunchedEffect
        while (true) {
            spot()?.let { VideoSync.axisOf(t, it.clip, it.offsetMs) }?.let { axis.doubleValue = it }
            delay(60)
        }
    }
    val withMap = trip != null && showMap
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val t = trip
            if (withMap && t != null) Box(Modifier.weight(1f).fillMaxHeight()) {
                val cursor by remember(t) { derivedStateOf { t.first.indexAtAxis(axis.doubleValue.toLong()) } }
                RouteMap(t.first, axis, null, false, emptyList(), emptyList()) { }
                DriveLabel(t.first, t.second, cursor, Modifier.align(Alignment.TopStart))
            }
            if (!withMap || showPicture) VideoPane(files, playing, rate, Modifier.weight(1f).fillMaxHeight()) { spot() }
        }
        Row(Modifier.fillMaxWidth().background(AppColors.Panel).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { playing = !playing }) { Text(stringResource(if (playing) R.string.btn_pause else R.string.btn_play)) }
            for (r in listOf(1, 10, 60)) FilterChip(selected = rate == r, onClick = { rate = r }, label = { Text("${r}×") })
            if (trip != null) ViewChips(showMap, showPicture) { m, p ->
                showMap = m
                showPicture = p
            }
            // Read here a few times a second only, so the picture above is not laid out again for every frame.
            val shown by produceState(0L, g) {
                while (true) {
                    value = at.doubleValue.toLong()
                    delay(150)
                }
            }
            Slider(shown.toFloat(), { at.doubleValue = it.toDouble() }, Modifier.weight(1f), valueRange = 0f..total.toFloat().coerceAtLeast(1f))
            Text(Fmt.duration(shown), color = AppColors.Muted)
        }
    }
}

@Composable
private fun VideoSettings(files: VideoFiles, status: EngineStatus?, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf<EngineConfig?>(null) }
    // Telegram can change it as well.
    LaunchedEffect(Unit) {
        while (true) {
            cfg = withContext(Dispatchers.IO) { files.readConfig() }
            delay(3_000)
        }
    }
    val c = cfg ?: return
    fun change(edit: (EngineConfig) -> EngineConfig) {
        cfg = edit(c)
        scope.launch(Dispatchers.IO) { EngineControl.change(context, edit) }
    }

    var afterCamera by remember { mutableStateOf<(EngineConfig) -> EngineConfig>({ it }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Over ADB it works without the permission as well, so a "no" does not stop it.
        change(afterCamera)
    }

    /** Changes the settings once Android has asked what it has to ask. */
    fun withPermission(p: String, edit: (EngineConfig) -> EngineConfig) {
        if (ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED) {
            change(edit)
        } else {
            afterCamera = edit
            ask.launch(arrayOf(p))
        }
    }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusPanel(c, status)
        Panel(Modifier.fillMaxWidth()) {
            Toggle(R.string.video_dashcam, R.string.video_dashcam_hint, c.dashcam) { on -> if (on) withPermission(Manifest.permission.CAMERA) { it.copy(dashcam = true) } else change { it.copy(dashcam = false) } }
            if (c.dashcam) {
                Toggle(R.string.video_audio, R.string.video_audio_hint, c.audio) { on -> if (on) withPermission(Manifest.permission.RECORD_AUDIO) { it.copy(audio = true) } else change { it.copy(audio = false) } }
            }
            Toggle(R.string.video_fine, R.string.video_fine_hint, c.fine) { on -> change { it.copy(fine = on) } }
            Text(stringResource(R.string.video_quota), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.video_quota_hint), fontSize = 13.sp, color = AppColors.Muted)
            Choices(listOf(2, 5, 10, 20, 40), c.quotaGb, { "$it GB" }) { v -> change { it.copy(quotaGb = v) } }
            // Measured: the encoder writes about a fifth more than it is asked for.
            val hours = c.quotaGb * 8_000.0 / ((if (c.fine) 8.0 else 4.0) * 1.22) / 3_600
            Text(stringResource(R.string.video_quota_time, Fmt.minutes((hours * 3_600_000).toLong())), fontSize = 13.sp, color = AppColors.Muted)
        }
        AdbPanel()
        Panel(Modifier.fillMaxWidth()) {
            val adb by EngineControl.adb.collectAsStateWithLifecycle()
            Toggle(R.string.video_sentry, R.string.video_sentry_hint, c.sentry) { on -> change { it.copy(sentry = on) } }
            if (c.sentry && adb != AdbState.ALLOWED) Text(stringResource(R.string.video_sentry_needs_adb), fontSize = 14.sp, color = AppColors.Warn)
            Text(stringResource(R.string.video_sens_motion), fontWeight = FontWeight.SemiBold)
            Levels(c.motion) { v -> change { it.copy(motion = v) } }
            // The car's sensors are silent while it is off, so there is no knock sensitivity to choose.
            Text(stringResource(R.string.video_no_shock), fontSize = 13.sp, color = AppColors.Muted)
            Text(stringResource(R.string.video_hours), fontWeight = FontWeight.SemiBold)
            Choices(listOf(1, 2, 4, 8, 12, 24), c.sentryHours, { Fmt.minutes(it * 3_600_000L) }) { v -> change { it.copy(sentryHours = v) } }
            Text(stringResource(R.string.video_power_hint), fontSize = 13.sp, color = AppColors.Muted)
            Toggle(R.string.video_test, R.string.video_test_hint, c.test) { on -> if (on) withPermission(Manifest.permission.CAMERA) { it.copy(test = true) } else change { it.copy(test = false) } }
            if (c.test && status?.mode == EngineMode.TEST) {
                val ago = SystemClock.elapsedRealtime() - status.seenUp
                Text(
                    if (status.seenUp > 0 && ago < 5_000) "● " + seenText(status.seen) else stringResource(R.string.video_test_quiet),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (status.seenUp > 0 && ago < 5_000) AppColors.Warn else AppColors.Muted,
                )
                Text(stringResource(R.string.video_test_jolt, Fmt.num(status.jolt, 1)), fontSize = 13.sp, color = AppColors.Muted)
            }
            Toggle(R.string.video_lock, R.string.video_lock_hint, c.lockNotice) { on -> change { it.copy(lockNotice = on) } }
        }
        WebPanel(c, status, ::change)
    }
}

@Composable
private fun seenText(seen: String): String {
    val (what, detail) = seen.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    return if (what == Clip.Reason.MOTION.name) {
        val views = listOf(R.string.cam_front, R.string.cam_rear, R.string.cam_left, R.string.cam_right)
        stringResource(R.string.mark_motion) + ": " + (detail.toIntOrNull()?.let { views.getOrNull(it) }?.let { stringResource(it) } ?: "")
    } else {
        stringResource(R.string.mark_shock) + ": $detail m/s²"
    }
}

@Composable
private fun StatusPanel(c: EngineConfig, s: EngineStatus?) {
    val trouble by EngineControl.trouble.collectAsStateWithLifecycle()
    val adb by EngineControl.adb.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.video_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        when {
            !c.wanted -> Text(stringResource(R.string.video_all_off), color = AppColors.Muted)
            s == null -> Text(stringResource(if (adb == AdbState.ALLOWED && trouble.isEmpty()) R.string.video_starting_adb else R.string.video_starting), color = AppColors.Warn)
            else -> {
                Text(
                    stringResource(
                        when (s.mode) {
                            EngineMode.IDLE -> R.string.video_mode_idle
                            EngineMode.DRIVE -> R.string.video_mode_drive
                            EngineMode.SENTRY -> R.string.video_mode_sentry
                            EngineMode.TEST -> R.string.video_mode_test
                            EngineMode.LOOK -> R.string.video_mode_look
                        },
                    ) + if (s.mode != EngineMode.IDLE) "  ·  ${Fmt.num(s.fps, 0)} fps  ·  ${s.size}" else "",
                    color = if (s.recording) AppColors.Accent else Color.Unspecified,
                )
                Text(stringResource(if (s.host == Engine.ADB) R.string.video_host_adb else R.string.video_host_app), fontSize = 13.sp, color = AppColors.Muted)
                if (s.error.isNotEmpty()) Text(stringResource(R.string.video_error, s.error), fontSize = 14.sp, color = AppColors.Warn)
                Text(
                    stringResource(R.string.video_space, Fmt.num(s.usedBytes / 1e9, 1), c.quotaGb.toString(), s.flagged.toString(), Fmt.num(s.freeBytes / 1e9, 1)),
                    fontSize = 13.sp, color = AppColors.Muted,
                )
                if (s.freeBytes in 1 until Engine.LITTLE_FREE) Text(stringResource(R.string.video_little_space), color = AppColors.Danger)
                if (s.volts != null) Text("12 V: ${Fmt.num(s.volts, 1)} V", fontSize = 13.sp, color = AppColors.Muted)
            }
        }
        if (trouble.isNotEmpty()) Text(trouble, fontSize = 13.sp, color = AppColors.Warn)
    }
}

@Composable
private fun AdbPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by EngineControl.adb.collectAsStateWithLifecycle()
    val live by RecorderState.live.collectAsStateWithLifecycle()
    // The question covers the screen, so it is only asked while the car stands.
    val parked = if (live.gear != null) live.gear == "P" else live.speedKmh < 1
    Panel(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.adb_title), fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.adb_hint), fontSize = 13.sp, color = AppColors.Muted)
        when (state) {
            AdbState.ALLOWED -> Text(stringResource(R.string.adb_allowed), color = AppColors.Accent)
            AdbState.ASKING -> Text(stringResource(R.string.adb_asking), color = AppColors.Warn)
            else -> {
                if (state == AdbState.REFUSED) Text(stringResource(R.string.adb_refused), color = AppColors.Warn)
                if (state == AdbState.OFF) Text(stringResource(R.string.adb_off), color = AppColors.Warn)
                if (parked) {
                    BigOutlinedButton(stringResource(R.string.adb_ask), { scope.launch(Dispatchers.IO) { EngineControl.ask(context) } })
                } else {
                    Text(stringResource(R.string.only_in_p), fontSize = 14.sp, color = AppColors.Warn)
                }
            }
        }
    }
}

@Composable
private fun WebPanel(c: EngineConfig, s: EngineStatus?, change: ((EngineConfig) -> EngineConfig) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Panel(Modifier.fillMaxWidth()) {
        Toggle(R.string.web_title, R.string.web_hint, c.web) { on ->
            if (on && c.webHash.isEmpty()) asking = true else change { it.copy(web = on) }
        }
        if (c.web) {
            Text(if (s?.web.isNullOrEmpty()) stringResource(R.string.web_no_network) else s!!.web, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            BigOutlinedButton(stringResource(R.string.web_password_new), { asking = true })
        }
        if (!BotLink.isPaired(LocalContext.current)) Text(stringResource(R.string.video_bot_hint), fontSize = 13.sp, color = AppColors.Muted)
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.web_password)) },
            text = {
                OutlinedTextField(text, { text = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.web_password_rule)) })
            },
            confirmButton = {
                TextButton(enabled = text.length >= 6, onClick = {
                    asking = false
                    val p = text
                    text = ""
                    scope.launch {
                        val salt = WebPassword.salt()
                        val hash = withContext(Dispatchers.Default) { WebPassword.hash(p, salt) }
                        change { it.copy(web = true, salt = salt, webHash = hash) }
                    }
                }) { Text(stringResource(R.string.btn_ok)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.btn_cancel)) } },
        )
    }
}

@Composable
private fun Toggle(title: Int, hint: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(hint), fontSize = 13.sp, color = AppColors.Muted)
        }
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> Choices(all: List<T>, now: T, name: @Composable (T) -> String, onPick: (T) -> Unit) {
    for (row in all.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (v in row) FilterChip(selected = v == now, onClick = { onPick(v) }, label = { Text(name(v)) })
    }
}

@Composable
private fun Levels(now: Sensitivity, onPick: (Sensitivity) -> Unit) = Choices(
    Sensitivity.values().toList(), now,
    { stringResource(when (it) { Sensitivity.LOW -> R.string.level_low; Sensitivity.MEDIUM -> R.string.level_medium; Sensitivity.HIGH -> R.string.level_high }) }, onPick,
)
