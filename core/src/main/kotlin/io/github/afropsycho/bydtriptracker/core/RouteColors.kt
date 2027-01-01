// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The colour a speed is drawn in, running smoothly from blue over green, yellow and orange to red. */
object SpeedColors {
    /** The speed at which a colour is pure: the middle of the band it stood for when the colours had hard limits. */
    private val at = doubleArrayOf(15.0, 45.0, 75.0, 105.0, 130.0)
    private val rgb = intArrayOf(0x5BB8FF, 0x3DDC97, 0xFFD60A, 0xFF9632, 0xFF5A5F)

    /** As 0xRRGGBB. */
    fun of(kmh: Double): Int {
        if (kmh <= at[0]) return rgb[0]
        for (i in 1 until at.size) {
            if (kmh <= at[i]) return mix(rgb[i - 1], rgb[i], (kmh - at[i - 1]) / (at[i] - at[i - 1]))
        }
        return rgb.last()
    }

    fun hex(kmh: Double): String = "#%06X".format(of(kmh))

    private fun mix(a: Int, b: Int, u: Double): Int {
        fun part(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * u).roundToInt() shl shift
        }
        return part(16) or part(8) or part(0)
    }
}

/** A short stretch of the route in one colour. */
class ColoredPiece(val lat: DoubleArray, val lon: DoubleArray, val speedKmh: Double)

/** The part of the world on screen. */
data class MapBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east

    fun grown(by: Double): MapBox {
        val h = (north - south) * by
        val w = (east - west) * by
        return MapBox(south - h, west - w, north + h, east + w)
    }
}

/**
 * Cuts a route into short pieces whose colours follow the speed. The speed is averaged over a
 * distance that grows with the length of what is shown: a long trip gets long, calm transitions,
 * and zooming in brings out the short changes.
 */
object RouteColors {
    fun pieces(t: Timeline, box: MapBox? = null, most: Int = 700): List<ColoredPiece> {
        if (t.size < 2) return emptyList()
        val runs = runs(t, box)
        val shownM = runs.sumOf { t.distM[it.last] - t.distM[it.first] }
        val step = max(MIN_PIECE_M, shownM / most)
        val half = max(MIN_SMOOTH_M, shownM * SMOOTH_SHARE) / 2
        val sums = speedSums(t)
        val out = ArrayList<ColoredPiece>()
        for (r in runs) cut(t, r, step, half, sums, out)
        return out
    }

    /** Stretches between breaks, and of those only what lies in [box] with one sample more at each end. */
    private fun runs(t: Timeline, box: MapBox?): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (part in parts(t)) {
            if (box == null) {
                if (part.last > part.first) out.add(part)
                continue
            }
            var from = -1
            for (i in part) {
                val inside = box.contains(t.path.lat[i], t.path.lon[i])
                if (inside && from < 0) from = max(part.first, i - 1)
                if (!inside && from >= 0) {
                    out.add(from..i)
                    from = -1
                }
            }
            if (from in 0 until part.last) out.add(from..part.last)
        }
        return out
    }

    private fun parts(t: Timeline): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = 0
        for (b in t.breaks) {
            out.add(from..b.afterIndex)
            from = b.afterIndex + 1
        }
        if (from < t.size) out.add(from until t.size)
        return out
    }

    /** Speed summed over distance, so that the average of any stretch is one subtraction. */
    private fun speedSums(t: Timeline): DoubleArray {
        val s = DoubleArray(t.size)
        for (i in 1 until t.size) {
            s[i] = s[i - 1] + (t.speedKmh[i] + t.speedKmh[i - 1]) / 2 * max(0.0, t.distM[i] - t.distM[i - 1])
        }
        return s
    }

    private fun cut(t: Timeline, run: IntRange, step: Double, half: Double, sums: DoubleArray, out: ArrayList<ColoredPiece>) {
        val part = parts(t).first { run.first in it }
        fun sumAt(d: Double): Double {
            // The sample before d, by halving.
            var lo = part.first
            var hi = part.last
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (t.distM[mid] <= d) lo = mid else hi = mid - 1
            }
            if (lo >= part.last) return sums[part.last]
            val w = t.distM[lo + 1] - t.distM[lo]
            val u = if (w <= 0) 0.0 else ((d - t.distM[lo]) / w).coerceIn(0.0, 1.0)
            return sums[lo] + (sums[lo + 1] - sums[lo]) * u
        }
        fun speedAround(d: Double, index: Int): Double {
            val a = max(t.distM[part.first], d - half)
            val b = min(t.distM[part.last], d + half)
            return if (b - a < 1.0) t.speedKmh[index] else (sumAt(b) - sumAt(a)) / (b - a)
        }

        val lat = ArrayList<Double>()
        val lon = ArrayList<Double>()
        var fromM = t.distM[run.first]
        fun add(la: Double, lo: Double) {
            lat.add(la)
            lon.add(lo)
        }
        fun close(toM: Double, index: Int) {
            if (lat.size >= 2) out.add(ColoredPiece(lat.toDoubleArray(), lon.toDoubleArray(), speedAround((fromM + toM) / 2, index)))
            val la = lat.last()
            val lo = lon.last()
            lat.clear()
            lon.clear()
            add(la, lo)
            fromM = toM
        }
        add(t.path.lat[run.first], t.path.lon[run.first])
        for (i in run.first until run.last) {
            val len = t.distM[i + 1] - t.distM[i]
            // Long samples are cut as well, so a fast car does not draw long stretches in one colour,
            // and the line follows the same curve the car does.
            val parts = min(MOST_PARTS, max(if (len > CURVE_FROM_M && step < len * 4) CURVE_PARTS else 1, (len / step).toInt() + 1))
            for (k in 1..parts) {
                val u = k.toDouble() / parts
                if (k == parts) {
                    add(t.path.lat[i + 1], t.path.lon[i + 1])
                } else {
                    val p = t.path.at(i, u)
                    add(p.lat, p.lon)
                }
                val at = t.distM[i] + len * u
                if (at - fromM >= step) close(at, i)
            }
        }
        if (lat.size >= 2) close(t.distM[run.last], run.last)
    }

    private const val MIN_PIECE_M = 4.0
    private const val MIN_SMOOTH_M = 20.0

    /** Every colour change takes at least this share of the route on screen. */
    private const val SMOOTH_SHARE = 0.02
    private const val CURVE_FROM_M = 6.0
    private const val CURVE_PARTS = 4
    private const val MOST_PARTS = 12
}
