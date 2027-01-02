// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.recorder.RecorderState

/**
 * Our own map on the instrument cluster. BYD's container service makes a display for it once the cluster
 * is switched to projection; see [io.github.afropsycho.bydtriptracker.nav.Cluster], which does that and
 * also takes care that the normal view comes back. Main thread only.
 */
object ClusterMap {
    private var window: MapPresentation? = null

    fun display(c: Context): Display? =
        (c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays.firstOrNull { it.name == DISPLAY && it.isValid }

    /** True when the map is on the cluster's display. */
    fun show(c: Context): Boolean {
        val d = display(c)
        val old = window
        if (old != null && old.isShowing && d != null && old.display.displayId == d.displayId) return true
        hide()
        if (d == null) return false
        // Which kind of window the display takes depends on how BYD made it, so the second is there for when the first is refused.
        for (type in listOf(null, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)) {
            try {
                val w = MapPresentation(LocaleHelper.wrap(c.applicationContext), d)
                window = w
                if (type != null) w.window?.setType(type)
                w.show()
                Log.i(TAG, "map on display ${d.displayId}, flags ${d.flags}, window type ${type ?: "its own"}")
                return true
            } catch (e: RuntimeException) {
                Log.w(TAG, "no window of type ${type ?: "its own"} on the cluster", e)
                hide()
            }
        }
        return false
    }

    fun hide() {
        val w = window ?: return
        window = null
        w.end()
    }

    private class MapPresentation(context: Context, display: Display) : Presentation(context, display) {
        private val owner = WindowOwner()
        private var content: ComposeView? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val w = window ?: return
            w.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            val v = ComposeView(context)
            content = v
            owner.open(w.decorView)
            v.setContent {
                CompositionLocalProvider(LocalMapPlace provides MapPlace(dark = true, fps = 20, clearRoads = true)) { ClusterContent() }
            }
            setContentView(v)
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }

        fun end() {
            content?.disposeComposition()
            owner.close()
            try {
                dismiss()
            } catch (_: RuntimeException) {
                // The display is gone already, and the window with it.
            }
        }
    }

    /** Only the middle is surely free of BYD's own speed and power: about a third of the width, from 16 to 75 % of the height. */
    @Composable
    private fun ClusterContent() {
        val nav by Navigator.state.collectAsStateWithLifecycle()
        val live by RecorderState.live.collectAsStateWithLifecycle()
        BoxWithConstraints(Modifier.fillMaxSize().background(BACK)) {
            FollowMap(nav, carPose(nav, live), following = true, onMovedByHand = {})
            // The same size in every car, whatever density BYD gave the display.
            val wide = constraints.maxWidth
            val high = constraints.maxHeight
            CompositionLocalProvider(LocalDensity provides Density((high / HIGH_DP).coerceAtLeast(0.5f), 1f)) {
                val edge = with(LocalDensity.current) { (high * 0.16f).toDp() }
                val room = with(LocalDensity.current) { (wide * 0.3f).toDp() }
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = edge).widthIn(max = room),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TurnStrip(nav, back = BACK, text = Color.White, accent = GREEN)
                    timeLeft(nav)?.let {
                        Text(
                            it, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(BACK.copy(alpha = 0.92f)).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }

    private const val HIGH_DP = 360f
    private val BACK = Color(0xFF0F1418)
    private val GREEN = Color(0xFF3DDC97)
    private const val TAG = "btt-cluster"

    /** As it was seen in the car: 1920 x 720, of com.xdja.containerservice. */
    private const val DISPLAY = "fission_bg_xdjaVirtualSurface"
}
