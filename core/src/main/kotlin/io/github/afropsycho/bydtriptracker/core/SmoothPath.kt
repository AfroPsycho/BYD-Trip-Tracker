// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The route of a [Timeline] with the GPS noise taken out and a position for every moment, not only
 * for the recorded samples. Between two samples the car follows a cubic curve, so it moves evenly
 * and turns without corners. Breaks are never smoothed or curved across.
 */
class SmoothPath(private val t: Timeline) {

    class Pose(val lat: Double, val lon: Double, val headingDeg: Double)

    val lat = DoubleArray(t.size)
    val lon = DoubleArray(t.size)

    /** Direction of travel at each sample, held while the car stands still. */
    val headingDeg = DoubleArray(t.size)

    private val breakAfter = BooleanArray(t.size)

    // Metres per degree at the start of the route; only used to compare lengths and directions.
    private val mLat = 111_195.0
    private val mLon = 111_195.0 * cos(Math.toRadians(if (t.size > 0) t.lat[0] else 0.0))

    init {
        for (b in t.breaks) breakAfter[b.afterIndex] = true
        var start = 0
        for (i in 0 until t.size) {
            if (breakAfter[i] || i == t.size - 1) {
                smoothRun(start, i)
                headings(start, i)
                start = i + 1
            }
        }
    }

    private fun smoothRun(a: Int, b: Int) {
        for (i in a..b) {
            // The window shrinks near the ends, so the first and last point stay where they are.
            val r = min(WEIGHTS.size - 1, min(i - a, b - i))
            var sum = 0.0
            var la = 0.0
            var lo = 0.0
            for (k in -r..r) {
                val w = WEIGHTS[if (k < 0) -k else k]
                sum += w
                la += w * (t.lat[i + k] - t.lat[i])
                lo += w * (t.lon[i + k] - t.lon[i])
            }
            lat[i] = t.lat[i] + la / sum
            lon[i] = t.lon[i] + lo / sum
        }
    }

    private fun headings(a: Int, b: Int) {
        var known = Double.NaN
        var firstKnown = -1
        for (i in a..b) {
            val p = max(a, i - 1)
            val n = min(b, i + 1)
            val dx = (lon[n] - lon[p]) * mLon
            val dy = (lat[n] - lat[p]) * mLat
            if (hypot(dx, dy) >= MIN_STEP_M) {
                known = norm(Math.toDegrees(atan2(dx, dy)))
                if (firstKnown < 0) firstKnown = i
            }
            headingDeg[i] = known
        }
        val fill = if (firstKnown >= 0) headingDeg[firstKnown] else 0.0
        for (i in a..b) if (headingDeg[i].isNaN()) headingDeg[i] = fill
    }

    /** Where the car is at [axisMs] on the drive axis. The timeline must not be empty. */
    fun at(axisMs: Double): Pose {
        val i = t.indexAtAxis(axisMs.toLong())
        if (i >= t.size - 1 || breakAfter[i]) return Pose(lat[i], lon[i], headingDeg[i])
        val span = (t.axisMs[i + 1] - t.axisMs[i]).toDouble()
        val u = if (span <= 0) 0.0 else ((axisMs - t.axisMs[i]) / span).coerceIn(0.0, 1.0)
        return at(i, u)
    }

    /** The point [u] (0..1) of the way from sample [i] to sample [i] + 1. */
    fun at(i: Int, u: Double): Pose {
        val span = (t.axisMs[i + 1] - t.axisMs[i]).toDouble()
        val chordX = (lon[i + 1] - lon[i]) * mLon
        val chordY = (lat[i + 1] - lat[i]) * mLat
        val chord = hypot(chordX, chordY)
        val a = tangent(i, span, chord)
        val b = tangent(i + 1, span, chord)
        val u2 = u * u
        val u3 = u2 * u
        val h1 = 3 * u2 - 2 * u3
        val h2 = u3 - 2 * u2 + u
        val h3 = u3 - u2
        val x = h1 * chordX + h2 * a.first + h3 * b.first
        val y = h1 * chordY + h2 * a.second + h3 * b.second
        val turn = (headingDeg[i + 1] - headingDeg[i] + 540.0) % 360.0 - 180.0
        return Pose(lat[i] + y / mLat, lon[i] + x / mLon, norm(headingDeg[i] + turn * u))
    }

    /** Speed at sample [i] in metres per [span], kept short enough that the curve cannot loop. */
    private fun tangent(i: Int, span: Double, chord: Double): Pair<Double, Double> {
        val p = if (i > 0 && !breakAfter[i - 1]) i - 1 else i
        val n = if (i < t.size - 1 && !breakAfter[i]) i + 1 else i
        val dt = (t.axisMs[n] - t.axisMs[p]).toDouble()
        if (dt <= 0) return 0.0 to 0.0
        val x = (lon[n] - lon[p]) * mLon * span / dt
        val y = (lat[n] - lat[p]) * mLat * span / dt
        val len = hypot(x, y)
        val limit = 1.5 * chord
        return if (len > limit && len > 0) x * limit / len to y * limit / len else x to y
    }

    private fun norm(deg: Double): Double = (deg % 360.0 + 360.0) % 360.0

    private companion object {
        val WEIGHTS = doubleArrayOf(6.0, 4.0, 1.0)
        const val MIN_STEP_M = 1.5
    }
}
