// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import kotlin.math.abs
import kotlin.math.atan2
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
    /** False from the first position that does not fit the route: the car is then where GPS says, not on the line. */
    val onLine: Boolean,
    /** How long it took from the first position that did not fit until [offRoute], in milliseconds. */
    val noticedAfterMs: Long,
    /** The car's place on the line. */
    val lat: Double,
    val lon: Double,
    /** How many stops on the way have been reached. */
    val stopsDone: Int = 0,
    /** To the next stop, or to the destination when no stop is left. */
    val toStopM: Double = 0.0,
    /**
     * Whether the car may be drawn on the line. Stricter than [onLine]: just past a missed turn a car still fits
     * the route, and drawn on the line it would stand still at the corner.
     */
    val onRoad: Boolean = false,
)

/**
 * Follows the car along a [NavRoute]. Positions are matched to the part of the line around the last
 * one, so a route that crosses or doubles back on itself is not mixed up. When positions stop (a
 * tunnel), [advance] moves the car on by the distance it drove.
 *
 * The car has left the route when it is away from the line, or beside it and heading elsewhere. The
 * direction gives a missed turn away before the distance does.
 *
 * A route may go back the way it came after a stop. So until a stop is reached only the part up to it
 * counts, and right after it the direction tells whether the car still arrives or already leaves.
 *
 * A route may be asked for from a point ahead of the car; [slackM] is how far ahead it may begin.
 */
class RouteTracker(val route: NavRoute, private val slackM: Double = 0.0) {

    private var alongM = 0.0
    private var located = false
    private var badSinceMs = -1L
    private var bad = 0
    private var bestAlongM = 0.0
    private var offRoute = false
    private var arrived = false
    private var onLine = false
    private var onRoad = false
    private var firstMs = -1L
    private var noticedAfterMs = 0L

    /** Stops reached. */
    private var stops = 0

    /** Where the stop just reached is, until the car is clearly past it; -1 otherwise. */
    private var leavingM = -1.0

    /** The part before this is done with: it lies before a stop the car has left. */
    private var floorM = 0.0

    /** End of the part the car can be on: the next stop, or the end. */
    private val limitM: Double get() = route.via.getOrNull(stops)?.offsetM ?: route.lengthM

    /** [headingDeg] is null when the direction is not known. */
    fun onPosition(
        tMs: Long, lat: Double, lon: Double, accuracyM: Double, speedKmh: Double, headingDeg: Double? = null,
    ): Progress {
        if (arrived) return progress()
        if (firstMs < 0) firstMs = tMs
        var end = limitM
        var near = if (located) match(lat, lon, max(floorM, alongM - BACK_M), minOf(alongM + AHEAD_M, end)) else match(lat, lon, 0.0, end)
        if (!located && near.first < 1.0 && near.second > NEAR_M && near.second <= slackM + NEAR_M && tMs - firstMs < REACH_START_MS) {
            // Still on the way to where the route begins.
            onLine = false
            onRoad = false
            return progress()
        }
        if (located && near.first > alongM + CLOSE_M) {
            // Where the route crosses itself further on, the part right ahead counts as long as the car fits it.
            val close = match(lat, lon, max(floorM, alongM - BACK_M), minOf(alongM + CLOSE_M, end))
            if (misfit(close, accuracyM, speedKmh, headingDeg, end) == Misfit.NONE) near = close
        }
        if (leavingM >= 0) {
            val coming = match(lat, lon, max(floorM, leavingM - BACK_M), leavingM)
            val going = match(lat, lon, leavingM, minOf(leavingM + AHEAD_M, end))
            val comes = misfit(coming, accuracyM, speedKmh, headingDeg, leavingM) == Misfit.NONE
            val goes = misfit(going, accuracyM, speedKmh, headingDeg, end) == Misfit.NONE
            val sure = headingDeg != null && speedKmh >= HEADING_KMH
            if (goes && (sure || !comes || going.second < coming.second)) {
                near = going
            } else {
                near = coming
                end = leavingM
            }
        }
        val misfit = misfit(near, accuracyM, speedKmh, headingDeg, end)
        if (misfit == Misfit.NONE) {
            alongM = near.first
            bestAlongM = max(bestAlongM, alongM)
            located = true
            onLine = true
            onRoad = hugs(near, accuracyM, speedKmh, headingDeg)
            bad = 0
            badSinceMs = -1
            offRoute = false
        } else if (speedKmh >= MOVING_KMH) {
            onLine = false
            onRoad = false
            if (badSinceMs < 0) badSinceMs = tMs
            // A wrong direction and a distance together are two signs; one alone has to last a little longer.
            bad += if (misfit == Misfit.BOTH) 2 else 1
            if (!offRoute && bad >= OFF_SIGNS && tMs - badSinceMs >= OFF_MS) {
                offRoute = true
                noticedAfterMs = tMs - badSinceMs
            }
        }
        checkArrival()
        return progress()
    }

    /** Whether a car at this place and heading could be driving this route. */
    fun fits(lat: Double, lon: Double, accuracyM: Double, speedKmh: Double, headingDeg: Double?): Boolean {
        val near = match(lat, lon, 0.0, limitM)
        if (near.first < 1.0 && near.second <= slackM + NEAR_M) {
            // Before the start: right as long as the start is not behind the car.
            if (headingDeg == null || near.second <= NEAR_M) return true
            return angle(headingDeg, bearing(lat, lon, route.lat[0], route.lon[0])) < 90
        }
        return misfit(near, accuracyM, speedKmh, headingDeg, limitM) == Misfit.NONE
    }

    private enum class Misfit { NONE, FAR, DIRECTION, BOTH }

    private fun misfit(near: Pair<Double, Double>, accuracyM: Double, speedKmh: Double, headingDeg: Double?, endM: Double): Misfit {
        val far = near.second > OFF_ROUTE_M + (accuracyM / 2).coerceIn(0.0, 25.0) ||
            // Driving back along the route is leaving it too.
            located && near.first < bestAlongM - BACKWARDS_M
        var wrong = false
        if (headingDeg != null && speedKmh >= HEADING_KMH && endM - near.first > LOOK_M) {
            // Where the route goes from here on, so that a turn just missed already counts.
            val a = route.pointAt(near.first)
            val b = route.pointAt(near.first + LOOK_M)
            val off = angle(headingDeg, bearing(a.first, a.second, b.first, b.second))
            wrong = off > WRONG_WAY_DEG || off > ELSEWHERE_DEG && near.second > NEAR_M
        }
        return when {
            far && wrong -> Misfit.BOTH
            far -> Misfit.FAR
            wrong -> Misfit.DIRECTION
            else -> Misfit.NONE
        }
    }

    /** Close to the line and going its way. */
    private fun hugs(near: Pair<Double, Double>, accuracyM: Double, speedKmh: Double, headingDeg: Double?): Boolean {
        if (near.second > (DRAW_M + accuracyM / 4).coerceAtMost(DRAW_MOST_M)) return false
        if (headingDeg == null || speedKmh < HEADING_KMH) return true
        // In a bend the car points somewhere between where it came from and where it goes.
        val a = route.pointAt(max(0.0, near.first - LOOK_M))
        val b = route.pointAt(near.first)
        val c = route.pointAt(near.first + LOOK_M)
        val before = if (near.first < 1) 180.0 else angle(headingDeg, bearing(a.first, a.second, b.first, b.second))
        val after = if (route.lengthM - near.first < 1) 180.0 else angle(headingDeg, bearing(b.first, b.second, c.first, c.second))
        // Past a corner only the new direction counts, otherwise a missed turn looks like a slow bend.
        return after < DRAW_DEG || before < DRAW_DEG && near.second < DRAW_BEND_M
    }

    private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        Math.toDegrees(atan2((lon2 - lon1) * cos(Math.toRadians(lat1)), lat2 - lat1))

    private fun angle(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** No position, but the car drove [metres] more. */
    fun advance(metres: Double): Progress {
        if (located && !arrived && !offRoute) {
            alongM = (alongM + metres).coerceAtMost(limitM)
            bestAlongM = max(bestAlongM, alongM)
            onLine = true
            onRoad = true
            checkArrival()
        }
        return progress()
    }

    private fun checkArrival() {
        if (!located || offRoute) return
        if (leavingM >= 0 && alongM > leavingM + LEFT_M) {
            floorM = leavingM
            leavingM = -1.0
        }
        val stop = route.via.getOrNull(stops)
        if (stop == null) {
            if (route.lengthM - alongM <= ARRIVED_M) arrived = true
        } else if (stop.offsetM - alongM <= ARRIVED_M) {
            if (leavingM >= 0) floorM = leavingM
            leavingM = stop.offsetM
            stops++
        }
    }

    /** Closest point of the line between two distances: how far along it is and how far from the car. */
    private fun match(lat: Double, lon: Double, fromM: Double, toM: Double): Pair<Double, Double> {
        val r = route
        val ky = 111_195.0
        val kx = ky * cos(Math.toRadians(lat))
        var bestD = Double.MAX_VALUE
        var bestM = alongM
        for (i in 0 until r.lat.size - 1) {
            if (r.cumM[i + 1] <= fromM && fromM > 0) continue
            if (r.cumM[i] >= toM) break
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
        val reachedM = if (stops > 0) r.via[stops - 1].offsetM else -1.0
        val i = r.steps.indexOfFirst {
            it.maneuver == Maneuver.ARRIVE || it.maneuver != Maneuver.DEPART && it.offsetM > alongM + PASSED_M &&
                !(it.maneuver == Maneuver.WAYPOINT && it.offsetM <= reachedM)
        }
        val next = if (i >= 0) r.steps[i] else null
        val after = if (i >= 0) r.steps.getOrNull(i + 1) else null
        val then = if (next != null && after != null && after.offsetM - next.offsetM <= THEN_M) after else null
        val at = r.pointAt(alongM)
        return Progress(
            alongM = alongM,
            remainingM = max(0.0, r.lengthM - alongM),
            remainingS = max(0.0, r.durationS - r.timeAt(alongM)),
            next = next,
            nextInM = if (next == null) 0.0 else max(0.0, next.offsetM - alongM),
            then = then,
            offRoute = offRoute,
            arrived = arrived,
            onLine = onLine,
            onRoad = onRoad,
            noticedAfterMs = noticedAfterMs,
            lat = at.first,
            lon = at.second,
            stopsDone = stops,
            toStopM = max(0.0, limitM - alongM),
        )
    }

    private companion object {
        const val BACK_M = 150.0
        const val AHEAD_M = 1_500.0
        const val CLOSE_M = 150.0
        const val OFF_ROUTE_M = 30.0

        /** Closer than this is on the road, whatever its width and however GPS wanders. */
        const val NEAR_M = 14.0

        /** How far along the route its direction is taken. */
        const val LOOK_M = 20.0
        const val ELSEWHERE_DEG = 45.0
        const val WRONG_WAY_DEG = 120.0

        /** Slower than this, the direction from GPS is not to be trusted. */
        const val HEADING_KMH = 10.0
        const val REACH_START_MS = 10_000L
        const val BACKWARDS_M = 60.0
        const val OFF_SIGNS = 3
        const val OFF_MS = 900L
        const val DRAW_M = 10.0
        const val DRAW_MOST_M = 18.0
        const val DRAW_BEND_M = 6.0
        const val DRAW_DEG = 35.0
        const val MOVING_KMH = 5.0
        const val ARRIVED_M = 30.0
        const val PASSED_M = 8.0

        /** This far past a stop, the car has left it. */
        const val LEFT_M = 60.0
        const val THEN_M = 200.0
    }
}
