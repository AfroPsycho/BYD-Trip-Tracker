// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/**
 * Turns the music down for a sentence and back up afterwards. BYD head units ignore the usual request for that,
 * so the volume of the media channel itself is changed. Whoever turns the knob meanwhile wins. Main thread only.
 */
object MusicVolume {
    private const val SHARE = 0.4
    private const val STEP_MS = 70L

    private val main = Handler(Looper.getMainLooper())
    private var audio: AudioManager? = null
    private var context: Context? = null

    /** What it was before, or -1 while nothing is turned down. */
    private var before = -1

    /** What was set last. Another value now means that somebody else changed it. */
    private var mine = -1
    private val raise = Runnable(::up)

    private fun prefs(c: Context) = c.getSharedPreferences("music", Context.MODE_PRIVATE)

    private fun now() = audio!!.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun set(v: Int) {
        audio!!.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        mine = now()
        prefs(context!!).edit().putInt("before", before).putInt("mine", mine).apply()
    }

    private fun forget() {
        before = -1
        mine = -1
        main.removeCallbacks(raise)
        prefs(context!!).edit().clear().apply()
    }

    private fun use(c: Context) {
        if (audio != null) return
        context = c.applicationContext ?: c
        audio = context!!.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    /** The app may have been ended in the middle of a sentence, for example with the car. Then the music is still low. */
    fun recover(c: Context) = quietly {
        use(c)
        if (before >= 0) return@quietly
        val p = prefs(context!!)
        val was = p.getInt("before", -1)
        if (was >= 0 && now() == p.getInt("mine", -1)) audio!!.setStreamVolume(AudioManager.STREAM_MUSIC, was, 0)
        if (was >= 0) forget()
    }

    fun down(c: Context) = quietly {
        recover(c)
        main.removeCallbacks(raise)
        if (before >= 0 && now() != mine) forget()
        // Done without music too: the car's own radio does not show up as music.
        if (before < 0) before = now()
        val low = (before * SHARE).roundToInt().coerceAtLeast(1)
        if (low >= before) return@quietly forget()
        set(low)
        // The head unit does not let itself be changed.
        if (mine == before) forget()
    }

    /** In a few steps, so that the music does not jump back. */
    fun up(): Unit = quietly {
        if (before < 0) return@quietly
        main.removeCallbacks(raise)
        if (now() != mine) return@quietly forget()
        val was = mine
        set((mine + (before * (1 - SHARE) / 4).roundToInt().coerceAtLeast(1)).coerceAtMost(before))
        if (mine >= before || mine == was) forget() else main.postDelayed(raise, STEP_MS)
    }

    private fun quietly(work: () -> Unit) {
        try {
            work()
        } catch (_: SecurityException) {
            // "Do not disturb" can forbid it. The sentence is spoken all the same.
        }
    }
}
