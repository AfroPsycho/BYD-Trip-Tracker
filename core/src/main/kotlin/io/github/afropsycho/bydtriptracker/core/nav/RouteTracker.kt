// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** Where the car is on its route. */
data class Progress(
    /** Metres driven along the route. */
    val alongM: Double,
    val remainingM: Double,
    val remainingS: Double,
    /** The next thing to do and how far away it is. */
    val next: RouteStep?,
    val nextInM: Double,
    /** What follows it, when it comes so soon after that both should be known together. */
    val then: RouteStep?,
    val offRoute: Boolean,
    val arrived: Boolean,
    /** The car's place on the line. */
    val lat: Double,
    val lon: Double,
)

/**
 * Follows the car along a [NavRoute]. Positions are matched to the part of the line around the last
 * one, so a route that crosses or doubles back on itself is not mixed up. When positions stop (a
 * tunnel), [advance] moves the car on by the distance it drove.
 */
class RouteTracker(val route: NavRoute) {

    private var alongM = 0.0
    private var located = false
    private var badSinceMs = -1L
    private var bad = 0
    private var bestAlongM = 0.0
    private var offRoute = false
    private var arrived = false

    fun onPosition(tMs: Long, lat: Double, lon: Double, accuracyM: Double, speedKmh: Double): Progress {
        if (arrived) return progress()
        val near = if (located) match(lat, lon, alongM - BACK_M, alongM + AHEAD_M) else match(lat, lon, 0.0, route.lengthM)
        val limit = OFF_ROUTE_M + accuracyM.coerceIn(0.0, 40.0)
        // Driving back along the route is leaving it too.
        val backwards = located && near.first < bestAlongM - BACKWARDS_M
        if (near.second <= limit && !backwards) {
            alongM = near.first
            bestAlongM = max(bestAlongM, alongM)
            located = true
            bad = 0
            badSinceMs = -1
            offRoute = false
        } else if (speedKmh >= MOVING_KMH) {
            if (badSinceMs < 0) badSinceMs = tMs
            bad++
            if (bad >= OFF_FIXES && tMs - badSinceMs >= OFF_MS) offRoute = true
        }
        checkArrival()
        return progress()
    }

    /** No position, but the car drove [metres] more. */
    fun advance(metres: Double): Progress {
        if (located && !arrived && !offRoute) {
            alongM = (alongM + metres).coerceAtMost(route.lengthM)
            bestAlongM = max(bestAlongM, alongM)
            checkArrival()
        }
        return progress()
    }

    private fun checkArrival() {
        if (located && !offRoute && route.lengthM - alongM <= ARRIVED_M) arrived = true
    }

    /** Closest point of the line between two distances: how far along it is and how far from the car. */
    private fun match(lat: Double, lon: Double, fromM: Double, toM: Double): Pair<Double, Double> {
        val r = route
        val ky = 111_195.0
        val kx = ky * cos(Math.toRadians(lat))
        var bestD = Double.MAX_VALUE
        var bestM = alongM
        for (i in 0 until r.lat.size - 1) {
            if (r.cumM[i + 1] < fromM) continue
            if (r.cumM[i] > toM) break
            val ax = (r.lon[i] - lon) * kx
            val ay = (r.lat[i] - lat) * ky
            val dx = (r.lon[i + 1] - r.lon[i]) * kx
            val dy = (r.lat[i + 1] - r.lat[i]) * ky
            val len2 = dx * dx + dy * dy
            val u = if (len2 <= 0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val d = hypot(ax + u * dx, ay + u * dy)
            if (d < bestD) {
                bestD = d
                bestM = r.cumM[i] + u * (r.cumM[i + 1] - r.cumM[i])
            }
        }
        return bestM to bestD
    }

    private fun progress(): Progress {
        val r = route
        // The start is not something to do, and a point just passed is done.
        val i = r.steps.indexOfFirst { it.maneuver != Maneuver.DEPART && it.offsetM > alongM + PASSED_M || it.maneuver == Maneuver.ARRIVE }
        val next = if (i >= 0) r.steps[i] else null
        val after = if (i >= 0) r.steps.getOrNull(i + 1) else null
        val then = if (next != null && after != null && after.offsetM - next.offsetM <= THEN_M) after else null
        var k = r.cumM.binarySearch(alongM)
        if (k < 0) k = (-k - 2).coerceIn(0, r.cumM.size - 1)
        val e = (k + 1).coerceAtMost(r.cumM.size - 1)
        val span = r.cumM[e] - r.cumM[k]
        val u = if (span <= 0) 0.0 else ((alongM - r.cumM[k]) / span).coerceIn(0.0, 1.0)
        return Progress(
            alongM = alongM,
            remainingM = max(0.0, r.lengthM - alongM),
            remainingS = max(0.0, r.durationS - r.timeAt(alongM)),
            next = next,
            nextInM = if (next == null) 0.0 else max(0.0, next.offsetM - alongM),
            then = then,
            offRoute = offRoute,
            arrived = arrived,
            lat = r.lat[k] + (r.lat[e] - r.lat[k]) * u,
            lon = r.lon[k] + (r.lon[e] - r.lon[k]) * u,
        )
    }

    private companion object {
        const val BACK_M = 150.0
        const val AHEAD_M = 1_500.0
        const val OFF_ROUTE_M = 35.0
        const val BACKWARDS_M = 60.0
        const val OFF_FIXES = 4
        const val OFF_MS = 3_000L
        const val MOVING_KMH = 5.0
        const val ARRIVED_M = 30.0
        const val PASSED_M = 8.0
        const val THEN_M = 200.0
    }
}
