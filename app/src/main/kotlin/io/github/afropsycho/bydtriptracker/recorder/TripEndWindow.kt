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
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.ui.MapLook
import io.github.afropsycho.bydtriptracker.ui.isNight
import io.github.afropsycho.bydtriptracker.ui.isOnline
import io.github.afropsycho.bydtriptracker.ui.newMapView
import io.github.afropsycho.bydtriptracker.ui.showTrip
import org.maplibre.android.maps.MapView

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
    private var mapRuns = false
    private var titleView: TextView? = null
    private var valuesRow: LinearLayout? = null
    private var mergeButton: Button? = null
    private var merged = false
    private var buttonsRow: View? = null
    private var askRow: LinearLayout? = null
    private var noteView: TextView? = null

    /** A question is open: the window waits for the answer. */
    private var asking = false

    /** The trip "Details" opens: the drive, or the merged trip after merging. */
    private var journeyId = -1L

    class Content(val journeyId: Long, val title: String, val values: List<Pair<String, String>>, val route: Timeline)

    /** [autoMerged]: [content] is the merged trip already, and the window says so. */
    fun show(content: Content, canMerge: Boolean, autoMerged: Boolean, onOpen: (Long) -> Unit, onMerge: () -> Unit, onSplit: () -> Unit) {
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
        val m = newMapView(context, inWindow = true)
        m.onCreate(null)
        map = m
        val frame = FrameLayout(context).apply {
            setBackgroundColor(Color.rgb(15, 20, 24))
            addView(m, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        frame.addView(
            text(MapLook.of(Prefs(context), isNight(context)).credit, 11f, SOFT).apply { setPadding(dp(6), dp(2), dp(6), dp(2)) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END),
        )
        if (!online) {
            frame.addView(
                text(context.getString(R.string.map_offline), 14f, Color.rgb(255, 180, 84)).apply { setPadding(dp(10), dp(8), dp(10), 0) },
            )
        }
        box.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (metrics.heightPixels * 0.42).toInt()))

        val buttons = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        buttonsRow = buttons
        buttons.addView(text("", 17f, Color.rgb(61, 220, 151), bold = true).also { noteView = it })
        merged = autoMerged
        if (autoMerged) noteView?.setText(R.string.auto_merged)
        if (canMerge) {
            mergeButton = button(if (autoMerged) R.string.btn_split else R.string.btn_merge_previous) {
                ask(if (merged) R.string.confirm_split else R.string.confirm_merge) {
                    // Off until it is done, so a second tap does nothing.
                    mergeButton?.isEnabled = false
                    if (merged) onSplit() else onMerge()
                }
            }.also { buttons.addView(it) }
        }
        buttons.addView(button(R.string.btn_details) {
            val id = journeyId
            hide()
            onOpen(id)
        })
        buttons.addView(button(R.string.btn_close) { hide() })
        box.addView(buttons)
        val question = LinearLayout(context).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        askRow = question
        box.addView(question)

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
            m.onStart()
            m.onResume()
            mapRuns = true
            fill(content)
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
        noteView?.let { note ->
            note.setText(if (merged) R.string.merge_done else R.string.split_done)
            note.postDelayed({ note.text = "" }, NOTE_MS)
        }
        hideLater()
    }

    /** Puts a question in the place of the buttons. */
    private fun ask(question: Int, onYes: () -> Unit) {
        val row = askRow ?: return
        fun done() {
            asking = false
            row.visibility = View.GONE
            buttonsRow?.visibility = View.VISIBLE
            hideLater()
        }
        row.removeAllViews()
        row.addView(text(context.getString(question), 18f, Color.WHITE, bold = true).apply { setPadding(0, 0, dp(16), 0) })
        val yes = button(R.string.btn_yes) {
            done()
            onYes()
        }
        // The tap that opened the question must not answer it as well.
        yes.isEnabled = false
        yes.postDelayed({ yes.isEnabled = true }, GUARD_MS)
        row.addView(yes)
        row.addView(button(R.string.btn_no) { done() })
        buttonsRow?.visibility = View.GONE
        row.visibility = View.VISIBLE
        asking = true
        handler.removeCallbacksAndMessages(null)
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
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        map?.let {
            showTrip(it, content.route)
        }
    }

    val isShown: Boolean get() = view != null

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        asking = false
        buttonsRow = null
        askRow = null
        noteView = null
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
            if (mapRuns) {
                it.onPause()
                it.onStop()
            }
            it.onDestroy()
        }
        map = null
        mapRuns = false
    }

    private fun hideLater() {
        handler.removeCallbacksAndMessages(null)
        if (asking) return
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
        const val SHOWN_MS = 60_000L
        const val NOTE_MS = 4_000L
        const val GUARD_MS = 600L
    }
}
