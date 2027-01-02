// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.media.MediaPlayer
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.VideoSync
import io.github.afropsycho.bydtriptracker.video.VideoFiles
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.math.abs

/**
 * Shows the picture of a given moment out of many short files. The moment is always decided by someone
 * else, the cursor of the trip or the slider of the video; this only runs after it. Main thread only.
 */
class ClipPlayer(context: Context, private val files: VideoFiles) {
    val view = LensView(context) {
        if (it == null) close()
        surface = it
    }
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var clip: Clip? = null
    private var ready = false
    private var seeking = false
    private var askedMs = -1L
    private var broken: Clip? = null

    /** Whether there is a film for the moment that cannot be played. */
    fun cannotPlay(spot: VideoSync.Spot?) = spot != null && spot.clip == broken

    /** Call about ten times a second. True when there is a picture for the moment. */
    fun show(spot: VideoSync.Spot?, playing: Boolean, rate: Int): Boolean {
        val s = surface
        if (spot == null || s == null) {
            if (spot == null) close()
            return spot != null
        }
        if (spot.clip == broken) return false
        if (spot.clip != clip) open(spot.clip, s)
        val p = player ?: return false
        if (!ready) return true
        try {
            if (playing && rate == 1) {
                if (!p.isPlaying) {
                    if (!seeking && abs(p.currentPosition - spot.offsetMs) > 150) seek(p, spot.offsetMs, true)
                    p.start()
                } else if (!seeking && abs(p.currentPosition - spot.offsetMs) > 500) {
                    seek(p, spot.offsetMs, true)
                }
            } else {
                if (p.isPlaying) p.pause()
                // Fast: single pictures, as quickly as the decoder can jump. Standing: exactly the moment.
                if (!seeking && abs(askedMs - spot.offsetMs) > (if (playing) 300 else 30)) seek(p, spot.offsetMs, !playing)
            }
        } catch (_: IllegalStateException) {
            broken = clip
            close()
            return false
        }
        return true
    }

    private fun seek(p: MediaPlayer, ms: Long, exact: Boolean) {
        seeking = true
        askedMs = ms
        p.seekTo(ms, if (exact) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC)
    }

    private fun open(c: Clip, s: Surface) {
        close()
        clip = c
        val p = MediaPlayer()
        player = p
        p.setOnPreparedListener { if (player === p) ready = true }
        p.setOnSeekCompleteListener { if (player === p) seeking = false }
        p.setOnErrorListener { _, _, _ ->
            if (player === p) {
                broken = c
                close()
            }
            true
        }
        try {
            p.setSurface(s)
            p.setDataSource(files.file(c).path)
            p.prepareAsync()
        } catch (_: IOException) {
            broken = c
            close()
        } catch (_: IllegalStateException) {
            broken = c
            close()
        }
    }

    fun close() {
        player?.release()
        player = null
        clip = null
        ready = false
        seeking = false
        askedMs = -1
    }
}

private val CAMERAS = listOf(R.string.cam_all, R.string.cam_front, R.string.cam_rear, R.string.cam_left, R.string.cam_right)

@Composable
fun CameraChips(camera: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, name) in CAMERAS.withIndex()) FilterChip(selected = camera == i, onClick = { onPick(i) }, label = { Text(stringResource(name)) })
    }
}

/** Which of the two are shown: the map and the picture. At least one of them always is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewChips(map: Boolean, picture: Boolean, onPick: (Boolean, Boolean) -> Unit) {
    val prefs = Prefs(LocalContext.current)
    fun pick(m: Boolean, p: Boolean) {
        prefs.videoMap = m
        prefs.videoPicture = p
        onPick(m, p)
    }
    FilterChip(selected = map, onClick = { pick(!map, if (map) true else picture) }, label = { Text(stringResource(R.string.view_map)) })
    FilterChip(selected = picture, onClick = { pick(if (picture) true else map, !picture) }, label = { Text(stringResource(R.string.nav_video)) })
}

/** Speed and street over the map. */
@Composable
fun DriveLabel(tl: Timeline, streets: Array<String?>?, i: Int, modifier: Modifier = Modifier) {
    Column(modifier.padding(10.dp).background(Color(0xB0000000), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(Fmt.speed(tl.speedKmh[i]), fontSize = 28.sp, color = Color.White, fontWeight = FontWeight.Bold)
        streets?.getOrNull(i)?.let { Text(it, fontSize = 20.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 420.dp)) }
    }
}

/** The video of the moment that [at] names, again and again. */
@Composable
fun VideoPane(files: VideoFiles, playing: Boolean, rate: Int, modifier: Modifier = Modifier, at: () -> VideoSync.Spot?) {
    val context = LocalContext.current
    val player = remember(files) { ClipPlayer(context, files) }
    DisposableEffect(player) { onDispose { player.close() } }
    val now by rememberUpdatedState(at)
    val runs by rememberUpdatedState(playing)
    val speed by rememberUpdatedState(rate)
    var has by remember { mutableStateOf(true) }
    var unreadable by remember { mutableStateOf(false) }
    val prefs = remember { Prefs(context) }
    var camera by remember { mutableIntStateOf(prefs.videoCamera) }
    LaunchedEffect(player) {
        while (true) {
            val spot = now()
            has = player.show(spot, runs, speed)
            unreadable = player.cannotPlay(spot)
            delay(80)
        }
    }
    var flat by remember { mutableStateOf(true) }
    LaunchedEffect(player, camera, flat) {
        player.view.camera = camera
        player.view.flat = flat
    }
    // The buttons have a row of their own: over the picture they would hide the lower cameras.
    Column(modifier.background(Color.Black), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView({ player.view }, Modifier.aspectRatio(4f / 3f).fillMaxSize())
            if (!has) {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    Text(stringResource(if (unreadable) R.string.video_unreadable else R.string.video_none_here), fontSize = 20.sp, color = AppColors.Muted)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CameraChips(camera) {
                camera = it
                prefs.videoCamera = it
            }
            FilterChip(selected = !flat, onClick = { flat = !flat }, label = { Text(stringResource(R.string.video_fisheye)) })
        }
    }
}
