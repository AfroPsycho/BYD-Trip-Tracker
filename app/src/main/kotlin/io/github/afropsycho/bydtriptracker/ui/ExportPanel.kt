// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.ExportPlan
import io.github.afropsycho.bydtriptracker.core.video.VideoSync
import io.github.afropsycho.bydtriptracker.maps.MapFiles
import io.github.afropsycho.bydtriptracker.maps.Streets
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import io.github.afropsycho.bydtriptracker.video.ExportState
import io.github.afropsycho.bydtriptracker.video.ExportTarget
import io.github.afropsycho.bydtriptracker.video.TripSticker
import io.github.afropsycho.bydtriptracker.video.VideoExport
import io.github.afropsycho.bydtriptracker.video.VideoFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.snapshotter.MapSnapshotter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.max

/** The button, and while it works the progress, of making one video of a part of the trip. [from] and [to] are on the drive axis. */
@Composable
internal fun ExportPanel(tl: Timeline, sync: VideoSync, files: VideoFiles, from: Long, to: Long, chosen: Boolean) {
    var asking by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    // Not that of the dialog, which is gone as soon as it is answered.
    val scope = rememberCoroutineScope()
    ExportButton(R.string.export_title, preparing, Modifier.fillMaxWidth()) { asking = true }
    if (asking) ExportDialog(tl, sync, files, from, to, chosen, scope, { preparing = it }) { asking = false }
}

/** Copies the chosen recordings as they are. */
@Composable
internal fun CopyPanel(files: VideoFiles, clips: List<Clip>) {
    val context = LocalContext.current.applicationContext
    var asking by remember { mutableStateOf(false) }
    ExportButton(R.string.copy_title, false, Modifier) { asking = true }
    if (!asking) return
    var target by remember { mutableStateOf<ExportTarget?>(null) }
    val bytes by produceState(0L, clips) { value = withContext(Dispatchers.IO) { clips.sumOf { files.file(it).length() } } }
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.copy_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.copy_hint), fontSize = 14.sp, color = AppColors.Muted)
                Targets(target, true) { target = it }
                Text(stringResource(R.string.copy_size, clips.size, bytes / 1_000_000), fontSize = 14.sp, color = AppColors.Muted)
            }
        },
        confirmButton = {
            TextButton(enabled = target != null, onClick = {
                asking = false
                target?.let { VideoExport.copy(context, files, clips, it) }
            }) { Text(stringResource(R.string.export_start)) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.btn_cancel)) } },
    )
}

/** A button that only works in P, and how the work is going. */
@Composable
private fun ExportButton(title: Int, preparing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val state by VideoExport.state.collectAsStateWithLifecycle()
    val live by RecorderState.live.collectAsStateWithLifecycle()
    val parked = if (live.gear != null) live.gear == "P" else live.speedKmh < 1
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val s = state) {
            is ExportState.Running -> {
                Text(stringResource(R.string.export_running, s.percent), color = AppColors.Accent)
                BigOutlinedButton(stringResource(R.string.btn_cancel), { VideoExport.cancel() }, modifier)
            }
            is ExportState.Done -> Text(
                stringResource(R.string.export_done, s.place) + if (s.skipped > 0) "\n" + stringResource(R.string.export_skipped, s.skipped) else "",
                fontSize = 14.sp, color = AppColors.Accent,
            )
            is ExportState.Failed -> Text(
                when (s.why) {
                    ExportState.Why.CANCELLED -> stringResource(R.string.export_cancelled)
                    ExportState.Why.MOVING -> stringResource(R.string.export_moving)
                    ExportState.Why.STORAGE -> stringResource(R.string.export_storage)
                    ExportState.Why.OTHER -> stringResource(R.string.export_failed, s.detail)
                },
                fontSize = 14.sp, color = AppColors.Warn,
            )
            ExportState.Idle -> Unit
        }
        if (state !is ExportState.Running) {
            when {
                preparing -> Text(stringResource(R.string.export_preparing), color = AppColors.Muted)
                parked -> BigOutlinedButton(stringResource(title), onClick, modifier)
                else -> Text(stringResource(title) + ": " + stringResource(R.string.only_in_p), fontSize = 13.sp, color = AppColors.Muted)
            }
        }
    }
}

/** The head unit, the disks that are plugged in, and a folder of the person's choice. [disk] prefers a disk. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Targets(target: ExportTarget?, disk: Boolean, onPick: (ExportTarget) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var round by remember { mutableIntStateOf(0) }
    var noPicker by remember { mutableStateOf(false) }
    // A disk can be plugged in while the question is open.
    val all by produceState(emptyList<ExportTarget>(), round) {
        while (true) {
            value = withContext(Dispatchers.IO) { ExportTarget.all(context, prefs.exportFolder) }
            delay(2_000)
        }
    }
    LaunchedEffect(all) {
        if (all.isNotEmpty() && target !in all) onPick(if (disk) all.last() else all.first())
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Then it holds only until the app ends.
            }
            prefs.exportFolder = uri.toString()
            ExportTarget.folder(context, uri)?.let(onPick)
            round++
        }
    }
    Text(stringResource(R.string.export_to), fontSize = 14.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in all) FilterChip(selected = t == target, onClick = { onPick(t) }, label = { Text(t.label) })
        FilterChip(selected = false, onClick = {
            try {
                pick.launch(null)
            } catch (_: ActivityNotFoundException) {
                noPicker = true
            }
        }, label = { Text(stringResource(R.string.export_pick)) })
    }
    if (noPicker) Text(stringResource(R.string.export_no_picker), fontSize = 13.sp, color = AppColors.Warn)
    else if (all.size == 1) Text(stringResource(R.string.export_no_disk), fontSize = 13.sp, color = AppColors.Muted)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportDialog(
    tl: Timeline, sync: VideoSync, files: VideoFiles, from: Long, to: Long, chosen: Boolean, scope: CoroutineScope,
    onPreparing: (Boolean) -> Unit, onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { Prefs(context) }
    // As it was last watched.
    var camera by remember { mutableIntStateOf(prefs.videoCamera) }
    var map by remember { mutableStateOf(prefs.videoMap) }
    var hide by remember { mutableStateOf(true) }
    var target by remember { mutableStateOf<ExportTarget?>(null) }
    val plan by produceState<ExportPlan?>(null, hide) { value = withContext(Dispatchers.Default) { ExportPlan.of(tl, sync, from, to, hide) } }
    val p = plan
    val some = p != null && p.pieces.isNotEmpty()
    val bytes = if (p == null) 0 else VideoExport.size(p, camera)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (chosen) R.string.export_part else R.string.export_whole), fontSize = 14.sp, color = AppColors.Muted)
                CameraChips(camera, Modifier.horizontalScroll(rememberScrollState())) { camera = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.export_map), Modifier.weight(1f))
                    Switch(checked = map, onCheckedChange = { map = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.export_hide), Modifier.weight(1f))
                    Switch(checked = hide, onCheckedChange = { hide = it })
                }
                Targets(target, false) { target = it }
                if (p != null) {
                    val large = bytes > VideoExport.LARGEST
                    Text(
                        if (!some) stringResource(R.string.export_nothing)
                        else if (large) stringResource(R.string.export_large)
                        else stringResource(R.string.export_size, Fmt.duration(p.lengthMs), bytes / 1_000_000),
                        fontSize = 14.sp, color = if (some && !large) AppColors.Muted else AppColors.Warn,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = some && target != null && bytes <= VideoExport.LARGEST, onClick = {
                val to1 = target!!
                onClose()
                onPreparing(true)
                scope.launch {
                    try {
                        val name = "BYD_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(tl.tMs[tl.indexAtAxis(p!!.fromAxis)])) + "_" + listOf("tum", "on", "arka", "sol", "sag")[camera] + ".mp4"
                        val width = withContext(Dispatchers.IO) { VideoExport.width(files, p, camera) }
                        val sticker = MapSticker.make(context, tl, p, width, camera == 0, map)
                        VideoExport.start(context, files, p, camera, to1, name, sticker)
                    } catch (e: java.io.IOException) {
                        VideoExport.fail(e.message ?: "")
                    } finally {
                        onPreparing(false)
                    }
                }
            }) { Text(stringResource(R.string.export_start)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.btn_cancel)) } },
    )
}

/** Speed and time, and above them the street and the map with the part of the way that the video shows. */
private class MapSticker(
    private val tl: Timeline,
    private val from: Int,
    side: Int,
    /** Null without a map. */
    private val map: Bitmap?,
    /** Where the samples from [from] on lie in [map]. */
    private val way: List<PointF>,
    /** For every sample of the trip, or null without street names. */
    private val streets: Array<String?>?,
    credit: String,
) : TripSticker {
    private val strip = side / 4
    private val mapH = if (way.isEmpty()) 0 else side
    override val width = side
    private val streetH = if (streets == null) 0 else side / 7
    override val height = mapH + streetH + strip
    private val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(out)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** What does not change from picture to picture. */
    private val ground: Bitmap? = if (mapH == 0) null else Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        c.drawColor(Color.rgb(15, 20, 24))
        if (map != null) c.drawBitmap(map, null, RectF(0f, 0f, side.toFloat(), side.toFloat()), paint)
        val line = Path()
        for ((i, p) in way.withIndex()) if (i == 0 || tl.breakAfter(from + i - 1) != null) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        pen.color = Color.WHITE
        pen.strokeWidth = side / 40f
        c.drawPath(line, pen)
        pen.color = Color.rgb(30, 120, 220)
        pen.strokeWidth = side / 65f
        c.drawPath(line, pen)
        if (map != null) {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = side / 26f }
            val w = text.measureText(credit)
            if (w > side * 0.96f) text.textSize *= side * 0.96f / w
            val wide = text.measureText(credit)
            text.color = Color.argb(190, 255, 255, 255)
            c.drawRect(side - wide - side * 0.03f, side - text.textSize * 1.5f, side.toFloat(), side.toFloat(), text)
            text.color = Color.rgb(40, 40, 40)
            c.drawText(credit, side - wide - side * 0.015f, side - text.textSize * 0.45f, text)
        }
    }

    override fun at(axisMs: Double): Bitmap {
        out.eraseColor(Color.TRANSPARENT)
        val i = tl.indexAtAxis(axisMs.toLong())
        val j = if (i + 1 < tl.size && tl.breakAfter(i) == null) i + 1 else i
        val span = (tl.axisMs[j] - tl.axisMs[i]).toDouble()
        val u = if (span <= 0) 0.0 else ((axisMs - tl.axisMs[i]) / span).coerceIn(0.0, 1.0)
        if (ground != null) {
            canvas.drawBitmap(ground, 0f, 0f, null)
            val a = way[(i - from).coerceIn(0, way.size - 1)]
            val b = way[(j - from).coerceIn(0, way.size - 1)]
            val x = (a.x + (b.x - a.x) * u).toFloat()
            val y = (a.y + (b.y - a.y) * u).toFloat()
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, width / 28f, paint)
            paint.color = PIN_END
            canvas.drawCircle(x, y, width / 40f, paint)
        }
        paint.color = Color.argb(170, 0, 0, 0)
        canvas.drawRect(0f, mapH.toFloat(), width.toFloat(), height.toFloat(), paint)
        paint.color = Color.WHITE
        val street = streets?.get(i)
        if (street != null) {
            paint.textSize = streetH * 0.66f
            val room = width * 0.92f
            val n = paint.breakText(street, true, room, null)
            canvas.drawText(if (n < street.length) street.take((n - 1).coerceAtLeast(1)) + "…" else street, width * 0.04f, mapH + streetH * 0.82f, paint)
        }
        paint.textSize = strip * 0.5f
        val base = mapH + streetH + strip * 0.67f
        canvas.drawText(Fmt.speed(tl.speedKmh[i] + (tl.speedKmh[j] - tl.speedKmh[i]) * u), width * 0.04f, base, paint)
        paint.textSize = strip * 0.42f
        val time = clock.format(Date(tl.tMs[i] + (axisMs - tl.axisMs[i]).toLong().coerceAtLeast(0)))
        canvas.drawText(time, width * 0.96f - paint.measureText(time), base, paint)
        return out
    }

    companion object {
        /** Main thread. Without the internet and without a map on the device, the way is drawn on plain ground. */
        suspend fun make(context: Context, tl: Timeline, plan: ExportPlan, videoWidth: Int, allCameras: Boolean, withMap: Boolean): TripSticker {
            val side = videoWidth * (if (allCameras) 18 else 30) / 100 / 2 * 2
            if (!withMap) return MapSticker(tl, 0, side, null, emptyList(), null, "")
            val streets = withContext(Dispatchers.Default) { Streets(context).along(tl).takeIf { s -> s.any { it != null } } }
            val a = tl.indexAtAxis(plan.fromAxis)
            val b = tl.indexAtAxis(plan.toAxis)
            var south = 90.0
            var north = -90.0
            var west = 180.0
            var east = -180.0
            for (i in a..b) {
                south = minOf(south, tl.lat[i])
                north = maxOf(north, tl.lat[i])
                west = minOf(west, tl.lon[i])
                east = maxOf(east, tl.lon[i])
            }
            // A square of at least 400 m with some room around the way.
            val squeeze = cos(Math.toRadians((south + north) / 2)).coerceAtLeast(0.01)
            val half = max(max(north - south, (east - west) * squeeze) / 2 * 1.2, 200 / 111_195.0)
            val midLat = (south + north) / 2
            val midLon = (west + east) / 2
            val look = MapLook.of(Prefs(context), false)
            val box = LatLngBounds.from(midLat + half, midLon + half / squeeze, midLat - half, midLon - half / squeeze)
            MapLibre.getInstance(context)
            MapFiles.install(context)
            val taken = withTimeoutOrNull(25_000) {
                suspendCancellableCoroutine<Pair<Bitmap, List<PointF>>?> { done ->
                    val s = MapSnapshotter(context, MapSnapshotter.Options(side, side).withPixelRatio(1f).withRegion(box).withLogo(false).withStyleBuilder(look.builder()))
                    done.invokeOnCancellation { s.cancel() }
                    s.start(
                        { shot ->
                            val points = (a..b).map { shot.pixelForLatLng(LatLng(tl.lat[it], tl.lon[it])) }
                            if (done.isActive) done.resume(shot.bitmap to points)
                        },
                        { if (done.isActive) done.resume(null) },
                    )
                }
            }
            val way = taken?.second ?: (a..b).map {
                PointF(
                    (side / 2 + (tl.lon[it] - midLon) * squeeze / half * side / 2).toFloat(),
                    (side / 2 - (tl.lat[it] - midLat) / half * side / 2).toFloat(),
                )
            }
            return withContext(Dispatchers.Default) { MapSticker(tl, a, side, taken?.first, way, streets, look.credit) }
        }
    }
}
