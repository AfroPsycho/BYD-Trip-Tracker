// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.ui.createMapView
import io.github.afropsycho.bydtriptracker.ui.isOnline
import io.github.afropsycho.bydtriptracker.ui.showRoute
import org.osmdroid.views.MapView

/**
 * A wide window over whatever is on screen: the numbers of the drive that just ended in one line and
 * the route below them. It goes away by itself some time after the last touch. Needs the "display
 * over other apps" permission. Main thread only.
 */
class TripEndWindow(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var map: MapView? = null
    private var titleView: TextView? = null
    private var valuesRow: LinearLayout? = null
    private var mergeButton: Button? = null
    private var merged = false

    /** The trip "Details" opens: the drive, or the merged trip after merging. */
    private var journeyId = -1L

    class Content(val journeyId: Long, val title: String, val values: List<Pair<String, String>>, val route: Timeline)

    fun show(content: Content, canMerge: Boolean, onOpen: (Long) -> Unit, onMerge: () -> Unit, onSplit: () -> Unit) {
        hide()
        val metrics = context.resources.displayMetrics
        val box = object : LinearLayout(context) {
            // Someone is looking at it: start the time again.
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                hideLater()
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 32, 39))
                setStroke(dp(2), Color.rgb(61, 220, 151))
                cornerRadius = dp(18).toFloat()
            }
        }
        box.addView(text("", 20f, Color.WHITE, bold = true).also { titleView = it })
        box.addView(LinearLayout(context).apply { setPadding(0, dp(8), 0, dp(10)) }.also { valuesRow = it })

        val online = isOnline(context)
        val m = createMapView(context)
        m.mapOverlay.isEnabled = online
        m.setUseDataConnection(online)
        map = m
        fill(content)
        val frame = FrameLayout(context).apply {
            setBackgroundColor(Color.rgb(15, 20, 24))
            addView(m, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        if (!online) {
            frame.addView(
                text(context.getString(R.string.map_offline), 14f, Color.rgb(255, 180, 84)).apply { setPadding(dp(10), dp(8), dp(10), 0) },
            )
        }
        box.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (metrics.heightPixels * 0.42).toInt()))

        val buttons = LinearLayout(context).apply { gravity = Gravity.END }
        merged = false
        if (canMerge) {
            mergeButton = button(R.string.btn_merge_previous) {
                // Off until the answer is there, so a second tap does nothing.
                mergeButton?.isEnabled = false
                if (merged) onSplit() else onMerge()
            }.also { buttons.addView(it) }
        }
        buttons.addView(button(R.string.btn_details) {
            val id = journeyId
            hide()
            onOpen(id)
        })
        buttons.addView(button(R.string.btn_close) { hide() })
        box.addView(buttons)

        val params = WindowManager.LayoutParams(
            (metrics.widthPixels * 0.94).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touches outside the window go to the app below it. The map needs hardware drawing.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
        try {
            wm.addView(box, params)
            view = box
            m.onResume()
            hideLater()
        } catch (_: Exception) {
            // The permission was taken back, or the firmware refuses: the notification is still there.
            hide()
        }
    }

    /** The trip was merged or split: new numbers, new route, and the button now does the opposite. */
    fun update(content: Content, merged: Boolean) {
        if (view == null) return
        this.merged = merged
        fill(content)
        mergeButton?.setText(if (merged) R.string.btn_split else R.string.btn_merge_previous)
        mergeButton?.isEnabled = true
        hideLater()
    }

    private fun fill(content: Content) {
        journeyId = content.journeyId
        titleView?.text = content.title
        valuesRow?.let { row ->
            row.removeAllViews()
            for ((label, value) in content.values) {
                val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                cell.addView(text(label, 13f, SOFT))
                cell.addView(text(value, 21f, Color.WHITE, bold = true))
                // The electricity cell holds three numbers.
                val weight = if (value.length > 14) 2.4f else 1f
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight))
            }
        }
        map?.let {
            it.overlays.clear()
            showRoute(it, content.route)
            it.invalidate()
        }
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        mergeButton = null
        titleView = null
        valuesRow = null
        val v = view
        view = null
        if (v != null) {
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        map?.let {
            it.onPause()
            it.onDetach()
        }
        map = null
    }

    private fun hideLater() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ hide() }, SHOWN_MS)
    }

    private fun text(value: String, size: Float, colour: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(colour)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(label: Int, action: () -> Unit) = Button(context).apply {
        setText(label)
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        // Grey while the merge or split is being done.
        setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(Color.rgb(125, 136, 145), Color.rgb(61, 220, 151)),
            ),
        )
        setBackgroundColor(Color.TRANSPARENT)
        minHeight = dp(56)
        setOnClickListener { action() }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        val SOFT = Color.rgb(200, 212, 221)
        const val SHOWN_MS = 30_000L
    }
}
