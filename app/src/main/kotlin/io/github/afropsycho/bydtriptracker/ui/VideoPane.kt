// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.afropsycho.bydtriptracker.R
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
class ClipPlayer(context: Context, private val files: VideoFiles) : TextureView.SurfaceTextureListener {
    val view = TextureView(context).also { it.surfaceTextureListener = this }
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var clip: Clip? = null
    private var ready = false
    private var seeking = false
    private var askedMs = -1L
    private var broken: Clip? = null

    /** 0 all four, 1..4 front, rear, left, right. */
    var camera = 0
        set(v) {
            field = v
            crop()
        }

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

    private fun crop() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        val m = Matrix()
        if (camera > 0) m.setScale(2f, 2f, if (camera % 2 == 1) 0f else w, if (camera < 3) 0f else h)
        view.setTransform(m)
        view.invalidate()
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) {
        surface = Surface(t)
        crop()
    }

    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = crop()

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        close()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
}

private val CAMERAS = listOf(R.string.cam_all, R.string.cam_front, R.string.cam_rear, R.string.cam_left, R.string.cam_right)

@Composable
fun CameraChips(camera: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, name) in CAMERAS.withIndex()) FilterChip(selected = camera == i, onClick = { onPick(i) }, label = { Text(stringResource(name)) })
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
    var camera by remember { mutableIntStateOf(0) }
    LaunchedEffect(player) {
        while (true) {
            has = player.show(now(), runs, speed)
            delay(80)
        }
    }
    LaunchedEffect(player, camera) { player.camera = camera }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView({ player.view }, Modifier.aspectRatio(4f / 3f).fillMaxSize())
        if (!has) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.video_none_here), fontSize = 20.sp, color = AppColors.Muted)
            }
        }
        CameraChips(camera, Modifier.align(Alignment.BottomCenter).padding(6.dp)) { camera = it }
    }
}
