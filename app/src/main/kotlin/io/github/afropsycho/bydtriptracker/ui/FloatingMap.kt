// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.FloatBox
import io.github.afropsycho.bydtriptracker.nav.MapShortcuts
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.recorder.RecorderState

/**
 * A small map over whatever is on screen. It can be dragged, and resized at its corner, and it stays
 * until it is closed, also after the head unit was off. It makes way for the app's own screens and
 * for the rear camera. Needs the "display over other apps" permission. Main thread only.
 */
object FloatingMap : Application.ActivityLifecycleCallbacks {
    private var view: ComposeView? = null
    private var owner: WindowOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private var manager: WindowManager? = null
    private var box = FloatBox()
    private var screenW = 0
    private var screenH = 0
    private var ownScreens = 0

    /** False without the permission. */
    fun open(c: Context): Boolean {
        if (!Settings.canDrawOverlays(c)) return false
        Prefs(c).floatingMap = true
        tick(c)
        return true
    }

    fun close(c: Context) {
        Prefs(c).floatingMap = false
        hide()
    }

    /** Called twice a second by the recording service. */
    fun tick(c: Context) {
        val want = Prefs(c).floatingMap && ownScreens == 0 && RecorderState.live.value.gear != "R" && Settings.canDrawOverlays(c)
        if (!want) {
            hide()
            return
        }
        if (view == null) show(c.applicationContext) else place()
    }

    private fun show(app: Context) {
        val c = LocaleHelper.wrap(app)
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        box = FloatBox.parse(Prefs(app).floatingMapBox)
        val p = WindowManager.LayoutParams(
            0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "btt-floating-map"
        }
        val v = ComposeView(c)
        val o = WindowOwner()
        params = p
        manager = wm
        view = v
        owner = o
        measure(app)
        o.open(v)
        v.setContent {
            CompositionLocalProvider(LocalMapPlace provides MapPlace(texture = true, fps = 30)) {
                AppTheme { Content(app) }
            }
        }
        try {
            wm.addView(v, p)
        } catch (_: RuntimeException) {
            // The permission was taken back, or the firmware refuses.
            hide()
        }
    }

    private fun measure(c: Context) {
        val m = c.resources.displayMetrics
        screenW = m.widthPixels
        screenH = m.heightPixels
        params?.let { p ->
            val (x, y, w, h) = box.on(screenW, screenH)
            p.x = x
            p.y = y
            p.width = w
            p.height = h
        }
    }

    /** Puts the window where [box] says, if it is not there already. */
    private fun place() {
        val p = params ?: return
        val v = view ?: return
        val old = listOf(p.x, p.y, p.width, p.height)
        measure(v.context.applicationContext)
        if (old == listOf(p.x, p.y, p.width, p.height)) return
        try {
            manager?.updateViewLayout(v, p)
        } catch (_: RuntimeException) {
        }
    }

    private fun hide() {
        val v = view ?: return
        view = null
        v.disposeComposition()
        owner?.close()
        owner = null
        params = null
        try {
            manager?.removeView(v)
        } catch (_: RuntimeException) {
        }
        manager = null
    }

    /** A finger on the window: dragging moves or resizes it, and a short touch is a tap. */
    private class Finger(private val resizes: Boolean, private val onTap: () -> Unit) {
        private var x = 0f
        private var y = 0f
        private var from = FloatBox()
        private var drags = false
        private var drawnUp = 0L

        fun on(e: MotionEvent): Boolean {
            val v = view ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.rawX
                    y = e.rawY
                    from = box
                    drags = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x
                    val dy = e.rawY - y
                    if (!drags && maxOf(Math.abs(dx), Math.abs(dy)) < ViewConfiguration.get(v.context).scaledTouchSlop) return true
                    drags = true
                    follow(dx, dy)
                    val up = SystemClock.elapsedRealtime()
                    // A new size makes the map draw everything anew, so not for every pixel.
                    if (resizes && up - drawnUp < RESIZE_MS) return true
                    drawnUp = up
                    place()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (drags) {
                        place()
                        Prefs(v.context).floatingMapBox = box.toString()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        onTap()
                    }
                }
            }
            return true
        }

        private fun follow(dx: Float, dy: Float) {
            val a = dx.toDouble() / screenW.coerceAtLeast(1)
            val b = dy.toDouble() / screenH.coerceAtLeast(1)
            box = if (resizes) from.resized(a, b) else from.moved(a, b)
        }
    }

    private fun launch(c: Context, i: Intent) {
        try {
            c.startActivity(i)
        } catch (_: RuntimeException) {
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Content(app: Context) {
        val nav by Navigator.state.collectAsStateWithLifecycle()
        val live by RecorderState.live.collectAsStateWithLifecycle()
        val body = remember { Finger(resizes = false) { launch(app, MapShortcuts.open(app)) } }
        val corner = remember { Finger(resizes = true) {} }
        val shape = RoundedCornerShape(16.dp)
        Box(Modifier.fillMaxSize().clip(shape).background(AppColors.Bg).border(2.dp, AppColors.Accent, shape)) {
            FollowMap(nav, carPose(nav, live), following = true, onMovedByHand = {}, modifier = Modifier.padding(2.dp))
            // Over the map: here a finger moves the window, not the map.
            Box(Modifier.fillMaxSize().pointerInteropFilter { body.on(it) })
            TurnStrip(nav, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = 64.dp))
            Sign("✕", stringResource(R.string.btn_close), Modifier.align(Alignment.TopEnd).clickable { close(app) })
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 56.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlaceBar(nav, onSearch = { launch(app, MapShortcuts.search(app)) }, onDetails = { launch(app, MapShortcuts.open(app)) })
            }
            Sign("◢", stringResource(R.string.map_resize), Modifier.align(Alignment.BottomEnd).pointerInteropFilter { corner.on(it) })
        }
    }

    @Composable
    private fun Sign(sign: String, label: String, modifier: Modifier) {
        Box(
            modifier.size(52.dp).padding(6.dp).clip(RoundedCornerShape(10.dp)).background(AppColors.Panel.copy(alpha = 0.92f))
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Text(sign, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.Text) }
    }

    override fun onActivityStarted(activity: Activity) {
        ownScreens++
        hide()
    }

    override fun onActivityStopped(activity: Activity) {
        ownScreens = (ownScreens - 1).coerceAtLeast(0)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private const val RESIZE_MS = 80L
}
