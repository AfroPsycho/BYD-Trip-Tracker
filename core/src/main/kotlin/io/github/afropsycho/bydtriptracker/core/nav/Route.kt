// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import io.github.afropsycho.bydtriptracker.core.Geo

/** Somewhere to go: a search result, a tapped point, home, work or a recent destination. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** What the driver has to do at a point of the route, whatever service the route came from. */
enum class Maneuver {
    DEPART, STRAIGHT,
    KEEP_LEFT, KEEP_RIGHT,
    SLIGHT_LEFT, LEFT, SHARP_LEFT,
    SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
    U_TURN, ROUNDABOUT,
    EXIT_LEFT, EXIT_RIGHT, MERGE, FERRY,

    /** A stop on the way. */
    WAYPOINT,
    ARRIVE,
}

/**
 * One instruction. [offsetM] is where on the route it applies and [offsetS] the planned driving time
 * up to there. [road] is the road the driver is on afterwards, or what the signs say; may be empty.
 */
data class RouteStep(
    val offsetM: Double,
    val offsetS: Double,
    val maneuver: Maneuver,
    val road: String = "",
    /** Which exit of a roundabout to take, counted from 1; 0 when not known. */
    val exit: Int = 0,
)

/** A stop on the way to the destination and where on the route it is. */
data class RouteStop(val place: Place, val offsetM: Double)

/** A planned route: its line, with the distance along it, and the instructions in driving order. */
class NavRoute(
    val lat: DoubleArray,
    val lon: DoubleArray,
    steps: List<RouteStep>,
    val durationS: Double,
    val destination: Place,
    /** The stops before the destination, in driving order. */
    val via: List<RouteStop> = emptyList(),
) {
    /** Metres from the start at each point of the line. */
    val cumM = DoubleArray(lat.size)

    val steps: List<RouteStep> =
        (steps + via.map { RouteStep(it.offsetM, 0.0, Maneuver.WAYPOINT) }).sortedBy { it.offsetM }

    init {
        require(lat.size == lon.size && lat.size >= 2) { "a route needs a line" }
        for (i in 1 until lat.size) cumM[i] = cumM[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i])
    }

    val lengthM: Double get() = cumM[cumM.size - 1]

    /** The line between two distances from the start, for drawing. */
    fun part(fromM: Double, toM: Double): RouteLine {
        val from = fromM.coerceIn(0.0, lengthM)
        val to = toM.coerceIn(from, lengthM)
        val la = ArrayList<Double>()
        val lo = ArrayList<Double>()
        fun add(p: Pair<Double, Double>) {
            la.add(p.first)
            lo.add(p.second)
        }
        add(pointAt(from))
        for (i in cumM.indices) if (cumM[i] > from && cumM[i] < to) add(lat[i] to lon[i])
        add(pointAt(to))
        return RouteLine(la.toDoubleArray(), lo.toDoubleArray())
    }

    /** The place [atM] metres from the start. */
    fun pointAt(atM: Double): Pair<Double, Double> {
        var k = cumM.binarySearch(atM)
        if (k < 0) k = (-k - 2).coerceIn(0, cumM.size - 1)
        val e = (k + 1).coerceAtMost(cumM.size - 1)
        val span = cumM[e] - cumM[k]
        val u = if (span <= 0) 0.0 else ((atM - cumM[k]) / span).coerceIn(0.0, 1.0)
        return (lat[k] + (lat[e] - lat[k]) * u) to (lon[k] + (lon[e] - lon[k]) * u)
    }

    /** Planned driving time from the start to [atM], between the known times of the instructions. */
    fun timeAt(atM: Double): Double {
        var m0 = 0.0
        var s0 = 0.0
        for (s in steps) {
            // A stop on the way has no planned time of its own.
            if (s.maneuver == Maneuver.WAYPOINT) continue
            if (s.offsetM >= atM && s.offsetM > m0) {
                return s0 + (s.offsetS - s0) * (atM - m0) / (s.offsetM - m0)
            }
            if (s.offsetM > m0) {
                m0 = s.offsetM
                s0 = s.offsetS
            }
        }
        val rest = lengthM - m0
        return if (rest <= 0) durationS else s0 + (durationS - s0) * ((atM - m0) / rest).coerceIn(0.0, 1.0)
    }
}

/** A piece of a line on the map. */
class RouteLine(val lat: DoubleArray, val lon: DoubleArray)

/** Decodes the compact line format that OSRM, Valhalla and GraphHopper answer with. */
object Polyline {
    /** [precision] is 5 or 6 decimal digits, depending on the service. */
    fun decode(text: String, precision: Int): Pair<DoubleArray, DoubleArray> {
        val factor = if (precision == 6) 1e6 else 1e5
        val lat = ArrayList<Double>()
        val lon = ArrayList<Double>()
        var i = 0
        var y = 0L
        var x = 0L
        fun next(): Long {
            var shift = 0
            var value = 0L
            while (true) {
                val b = text[i++].code - 63
                value = value or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (value and 1L != 0L) (value shr 1).inv() else value shr 1
        }
        while (i < text.length) {
            y += next()
            x += next()
            lat.add(y / factor)
            lon.add(x / factor)
        }
        return lat.toDoubleArray() to lon.toDoubleArray()
    }
}
