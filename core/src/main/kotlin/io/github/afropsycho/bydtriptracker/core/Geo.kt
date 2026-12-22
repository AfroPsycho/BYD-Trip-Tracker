// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(a)))
    }
}

/**
 * Adds up the distance of a drive from GPS fixes.
 * While the car is standing still the GPS position wanders by tens of metres; that is not counted.
 * A jump that no car could make in the elapsed time is replaced by speed x time.
 */
class DistanceAccumulator(
    private val stillKmh: Double = 1.0,
    private val maxKmh: Double = 260.0,
) {
    var totalM: Double = 0.0
        private set

    private var hasLast = false
    private var lastLat = 0.0
    private var lastLon = 0.0
    private var lastT = 0L
    private var lastSpeed = 0.0

    fun restore(totalM: Double, lat: Double, lon: Double, tMs: Long, speedKmh: Double) {
        this.totalM = totalM
        lastLat = lat
        lastLon = lon
        lastT = tMs
        lastSpeed = speedKmh
        hasLast = true
    }

    fun reset() {
        totalM = 0.0
        hasLast = false
    }

    /** Adds one fix and returns the new total in metres. */
    fun add(tMs: Long, lat: Double, lon: Double, speedKmh: Double): Double {
        if (hasLast) {
            val dt = (tMs - lastT) / 1000.0
            if (dt > 0) {
                var d = Geo.distanceM(lastLat, lastLon, lat, lon)
                val bound = maxKmh / 3.6 * dt
                if (d > bound) d = speedKmh / 3.6 * dt
                if (speedKmh < stillKmh && lastSpeed < stillKmh) d = 0.0
                totalM += d
            }
        }
        lastLat = lat
        lastLon = lon
        lastT = tMs
        lastSpeed = speedKmh
        hasLast = true
        return totalM
    }
}
