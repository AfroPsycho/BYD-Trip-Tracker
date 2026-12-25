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
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.afropsycho.bydtriptracker.R

/**
 * A question over whatever is on screen, with two answers. Without an answer it goes away by itself.
 * Needs the "display over other apps" permission. Main thread only.
 */
class AskWindow(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var detail: TextView? = null

    enum class Answer { YES, NO, NONE }

    /** False when the window cannot be shown; [onAnswer] is then never called. */
    fun show(title: String, lines: List<String>, yes: Int, no: Int, onAnswer: (Answer) -> Unit): Boolean {
        hide()
        if (!Settings.canDrawOverlays(context)) return false
        val metrics = context.resources.displayMetrics
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 32, 39))
                setStroke(dp(2), Color.rgb(47, 155, 255))
                cornerRadius = dp(18).toFloat()
            }
        }
        box.addView(text(title, 21f, Color.WHITE, bold = true))
        for (l in lines) box.addView(text(l, 18f, Color.rgb(200, 212, 221)).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(text("", 18f, Color.rgb(61, 220, 151), bold = true).apply { setPadding(0, dp(8), 0, 0) }.also { detail = it })
        fun answer(a: Answer) {
            hide()
            onAnswer(a)
        }
        val buttons = LinearLayout(context).apply { gravity = Gravity.END }
        for ((label, a) in listOf(no to Answer.NO, yes to Answer.YES)) {
            buttons.addView(
                Button(context).apply {
                    setText(label)
                    isAllCaps = false
                    setSingleLine()
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                    setTextColor(if (a == Answer.YES) Color.rgb(61, 220, 151) else Color.rgb(200, 212, 221))
                    setBackgroundColor(Color.TRANSPARENT)
                    minHeight = dp(64)
                    minWidth = dp(150)
                    // A tap meant for the app below, just as the window appears, must not answer it.
                    isEnabled = false
                    postDelayed({ isEnabled = true }, GUARD_MS)
                    setOnClickListener { answer(a) }
                },
            )
        }
        box.addView(buttons)
        val params = WindowManager.LayoutParams(
            (metrics.widthPixels * 0.6).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
        return try {
            wm.addView(box, params)
            view = box
            handler.postDelayed({ answer(Answer.NONE) }, SHOWN_MS)
            true
        } catch (_: Exception) {
            hide()
            false
        }
    }

    /** One more line, when it is known only later. */
    fun setDetail(value: String) {
        detail?.text = value
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        val v = view ?: return
        view = null
        detail = null
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
    }

    private fun text(value: String, size: Float, colour: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(colour)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val SHOWN_MS = 30_000L
        const val GUARD_MS = 700L
    }
}
