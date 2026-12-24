// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.afropsycho.bydtriptracker.R

/**
 * A small window over whatever is on screen with the numbers of the drive that just ended. It goes
 * away by itself. Needs the "display over other apps" permission. Main thread only.
 */
class TripEndWindow(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    fun show(
        title: String,
        subtitle: String,
        values: List<Pair<String, String>>,
        onOpen: () -> Unit,
        onMerge: (() -> Unit)?,
    ) {
        hide()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 32, 39))
                setStroke(dp(2), Color.rgb(61, 220, 151))
                cornerRadius = dp(18).toFloat()
            }
        }
        box.addView(text(title, 22f, Color.WHITE, bold = true))
        box.addView(text(subtitle, 15f, SOFT))
        for (pair in values.chunked(3)) {
            val row = LinearLayout(context).apply { setPadding(0, dp(12), 0, 0) }
            for ((label, value) in pair) {
                val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                cell.addView(text(label, 14f, SOFT))
                cell.addView(text(value, 24f, Color.WHITE, bold = true))
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            box.addView(row)
        }
        val buttons = LinearLayout(context).apply {
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        if (onMerge != null) buttons.addView(button(R.string.btn_merge_previous, onMerge))
        buttons.addView(button(R.string.btn_details, onOpen))
        buttons.addView(button(R.string.btn_close) {})
        box.addView(buttons)

        val width = minOf(dp(620), (context.resources.displayMetrics.widthPixels * 0.9).toInt())
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touches outside the window go to the app below it.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
        try {
            wm.addView(box, params)
            view = box
            handler.postDelayed({ hide() }, SHOWN_MS)
        } catch (_: Exception) {
            // The permission was taken back, or the firmware refuses: the notification is still there.
        }
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        val v = view ?: return
        view = null
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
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
        setTextColor(Color.rgb(61, 220, 151))
        setBackgroundColor(Color.TRANSPARENT)
        minHeight = dp(56)
        setOnClickListener {
            hide()
            action()
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        val SOFT = Color.rgb(200, 212, 221)
        const val SHOWN_MS = 30_000L
    }
}
