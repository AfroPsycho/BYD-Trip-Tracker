// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

import io.github.afropsycho.bydtriptracker.core.Timeline
import kotlin.math.abs

/** Which bits of which files make up the exported video of a part of a trip, in order. */
class ExportPlan(
    val pieces: List<Piece>,
    /** The part of the drive axis that was asked for, without what is hidden. */
    val fromAxis: Long,
    val toAxis: Long,
) {
    /** From [fromMs] to [toMs] within [clip]; [axisMs] is the moment of the trip where it begins. */
    data class Piece(val clip: Clip, val fromMs: Long, val toMs: Long, val axisMs: Long) {
        val lengthMs: Long get() = toMs - fromMs
    }

    val lengthMs: Long get() = pieces.sumOf { it.lengthMs }

    companion object {
        /** So much of the way is left out at both ends of the trip when they are to stay private. */
        const val HIDE_M = 300.0
        private const val STEP_MS = 200L

        fun of(t: Timeline, sync: VideoSync, from: Long, to: Long, hideEnds: Boolean): ExportPlan {
            var a = from.coerceIn(0, t.axisLengthMs)
            var b = to.coerceIn(a, t.axisLengthMs)
            if (hideEnds && t.size > 0) {
                val whole = t.distM[t.size - 1]
                val first = (0 until t.size).firstOrNull { t.distM[it] >= HIDE_M }
                val last = (t.size - 1 downTo 0).firstOrNull { t.distM[it] <= whole - HIDE_M }
                // Too short to hide the ends and still have something left.
                if (first == null || last == null || first >= last) return ExportPlan(emptyList(), a, a)
                a = maxOf(a, t.axisMs[first])
                b = minOf(b, t.axisMs[last])
                if (b <= a) return ExportPlan(emptyList(), a, a)
            }
            val out = ArrayList<Piece>()
            var cur: Piece? = null
            var at = a
            while (at <= b) {
                val s = sync.at(at.toDouble())
                val c = cur
                if (c != null && s != null && s.clip == c.clip && abs((s.offsetMs - c.fromMs) - (at - c.axisMs)) < STEP_MS * 2) {
                    cur = c.copy(toMs = maxOf(c.toMs, s.offsetMs))
                } else {
                    if (c != null && c.lengthMs > 0) out.add(c)
                    cur = s?.let { Piece(it.clip, it.offsetMs, it.offsetMs, at) }
                }
                if (at == b) break
                at = minOf(at + STEP_MS, b)
            }
            cur?.let { if (it.lengthMs > 0) out.add(it) }
            return ExportPlan(out, a, b)
        }
    }
}
