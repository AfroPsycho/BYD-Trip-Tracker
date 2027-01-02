// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.maps

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.tan

/** One square of the map. */
data class TileId(val z: Int, val x: Int, val y: Int)

/** The narrow strip of map along a route: what guidance needs when the internet goes away on the road. */
object Corridor {
    /** The deepest tiles there are, which the map enlarges, and a few coarser ones for when it is zoomed out. */
    private val ZOOMS = listOf(14, 12, 10, 8, 6)
    private const val STEP_M = 250.0
    private const val WIDE_M = 500.0
    private const val M_PER_DEG = 111_195.0

    /** In the order of driving, at most [most]; the far end of a very long route is then left out. */
    fun tiles(lat: DoubleArray, lon: DoubleArray, most: Int): List<TileId> {
        val out = LinkedHashSet<TileId>()
        fun around(la: Double, lo: Double) {
            val dy = WIDE_M / M_PER_DEG
            val dx = dy / cos(la * PI / 180).coerceAtLeast(0.1)
            for (z in ZOOMS) for (i in -1..1) for (j in -1..1) out.add(at(z, la + i * dy, lo + j * dx))
        }
        for (i in lat.indices) {
            if (out.size >= most) break
            if (i == 0) {
                around(lat[0], lon[0])
                continue
            }
            val north = (lat[i] - lat[i - 1]) * M_PER_DEG
            val east = (lon[i] - lon[i - 1]) * M_PER_DEG * cos(lat[i] * PI / 180)
            val steps = (kotlin.math.hypot(north, east) / STEP_M).toInt() + 1
            for (k in 1..steps) {
                val u = k.toDouble() / steps
                around(lat[i - 1] + (lat[i] - lat[i - 1]) * u, lon[i - 1] + (lon[i] - lon[i - 1]) * u)
            }
        }
        return out.take(most)
    }

    fun at(z: Int, lat: Double, lon: Double): TileId {
        val n = 1 shl z
        val x = floor((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)
        val y = floor((1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        return TileId(z, x, y)
    }
}

/** When something kept for a route has to go: a day after it was saved, but never under guidance that still runs. */
object KeepRule {
    const val DAY_MS = 24 * 3_600_000L

    /** A clock a little behind, as after a start without internet, changes nothing; one that is far off must not keep things forever. */
    fun over(savedMs: Long, nowMs: Long, guiding: Boolean): Boolean = !guiding && abs(nowMs - savedMs) >= DAY_MS
}
