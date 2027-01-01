// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** A stop between two parts of a journey: the car was switched off, charged, or the data had a long hole. */
class Break(
    /** The break sits between sample [afterIndex] and sample [afterIndex] + 1. */
    val afterIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val fromLat: Double,
    val fromLon: Double,
    val toLat: Double,
    val toLon: Double,
    /** Straight-line distance between where the part ended and where the next one began. */
    val gapDistanceM: Double,
    /** True when the break is between two recorded segments, false for a hole inside one segment. */
    val betweenSegments: Boolean,
) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * All samples of a journey (one or more segments, in time order) laid out as flat arrays so that
 * a slider can ask for numbers "up to this moment", "after this moment" or "between two moments".
 *
 * Time on the drive axis ([axisMs]) leaves the breaks out, so a stop of two hours does not
 * count as driving time and does not drag the average speed down.
 */
class Timeline(segments: List<List<Fix>>, gapMs: Long = DEFAULT_GAP_MS) {

    val size: Int
    val tMs: LongArray
    val axisMs: LongArray
    val lat: DoubleArray
    val lon: DoubleArray
    val alt: DoubleArray
    val speedKmh: DoubleArray
    val headingDeg: DoubleArray
    val distM: DoubleArray
    val batteryPct: DoubleArray
    val electricWh: DoubleArray
    val fuelMl: DoubleArray
    val regenWh: DoubleArray
    val powerKw: DoubleArray

    val fuelPct: DoubleArray

    /** Remaining range in km, battery and fuel together. */
    val rangeKm: DoubleArray
    /** See [Fix.upMs]; -1 for trips from before there was video. */
    val upMs: LongArray
    val boot: IntArray
    val segmentOf: IntArray
    val breaks: List<Break>

    private val cumMovingMs: LongArray
    private val cumAscent: DoubleArray
    private val cumDescent: DoubleArray

    init {
        val segs = segments.map { s -> s.sortedBy { it.tMs } }.filter { it.isNotEmpty() }
        val n = segs.sumOf { it.size }
        size = n
        tMs = LongArray(n)
        axisMs = LongArray(n)
        lat = DoubleArray(n)
        lon = DoubleArray(n)
        alt = DoubleArray(n)
        speedKmh = DoubleArray(n)
        headingDeg = DoubleArray(n)
        distM = DoubleArray(n)
        batteryPct = DoubleArray(n)
        electricWh = DoubleArray(n)
        fuelMl = DoubleArray(n)
        regenWh = DoubleArray(n)
        powerKw = DoubleArray(n)
        rangeKm = DoubleArray(n)
        fuelPct = DoubleArray(n)
        upMs = LongArray(n)
        boot = IntArray(n)
        segmentOf = IntArray(n)
        cumMovingMs = LongArray(n)
        cumAscent = DoubleArray(n)
        cumDescent = DoubleArray(n)
        val brk = ArrayList<Break>()

        var i = 0
        var distBase = 0.0
        var elecBase = 0.0
        var fuelBase = 0.0
        var regenBase = 0.0
        var ascBase = 0.0
        var descBase = 0.0
        var axis = 0L
        var moving = 0L

        for ((si, seg) in segs.withIndex()) {
            val start = i
            val smooth = Altitude.smooth(DoubleArray(seg.size) { seg[it].altM ?: Double.NaN })
            val (gain, loss) = Altitude.cumulativeGainLoss(smooth)

            for ((k, f) in seg.withIndex()) {
                val idx = start + k
                if (idx > 0) {
                    val prev = idx - 1
                    val dt = f.tMs - tMs[prev]
                    val sameSegment = k > 0
                    if (sameSegment && dt <= gapMs) {
                        axis += dt
                        if (f.speedKmh >= MOVING_KMH) moving += dt
                    } else {
                        brk.add(
                            Break(
                                afterIndex = prev,
                                startMs = tMs[prev],
                                endMs = f.tMs,
                                fromLat = lat[prev],
                                fromLon = lon[prev],
                                toLat = f.lat,
                                toLon = f.lon,
                                gapDistanceM = Geo.distanceM(lat[prev], lon[prev], f.lat, f.lon),
                                betweenSegments = !sameSegment,
                            )
                        )
                    }
                }
                tMs[idx] = f.tMs
                axisMs[idx] = axis
                lat[idx] = f.lat
                lon[idx] = f.lon
                alt[idx] = smooth[k]
                speedKmh[idx] = f.speedKmh
                headingDeg[idx] = f.headingDeg ?: Double.NaN
                distM[idx] = distBase + f.distM
                batteryPct[idx] = f.batteryPct ?: Double.NaN
                electricWh[idx] = f.electricWh?.let { elecBase + it } ?: Double.NaN
                fuelMl[idx] = f.fuelMl?.let { fuelBase + it } ?: Double.NaN
                regenWh[idx] = f.regenWh?.let { regenBase + it } ?: Double.NaN
                powerKw[idx] = f.powerKw ?: Double.NaN
                fuelPct[idx] = f.fuelPct ?: Double.NaN
                val ev = f.evRangeKm
                val fuel = f.fuelRangeKm
                rangeKm[idx] = if (ev == null && fuel == null) Double.NaN else (ev ?: 0.0) + (fuel ?: 0.0)
                upMs[idx] = f.upMs ?: -1
                boot[idx] = f.boot ?: -1
                segmentOf[idx] = si
                cumMovingMs[idx] = moving
                cumAscent[idx] = ascBase + gain[k]
                cumDescent[idx] = descBase + loss[k]
            }
            i += seg.size
            val last = i - 1
            distBase = distM[last]
            ascBase = cumAscent[last]
            descBase = cumDescent[last]
            elecBase = lastValid(electricWh, start, last) ?: elecBase
            fuelBase = lastValid(fuelMl, start, last) ?: fuelBase
            regenBase = lastValid(regenWh, start, last) ?: regenBase
        }
        breaks = brk
    }

    val isEmpty: Boolean get() = size == 0
    val startMs: Long get() = if (size == 0) 0L else tMs[0]
    val endMs: Long get() = if (size == 0) 0L else tMs[size - 1]

    /** Numbers for samples [from]..[to], both included. */
    fun stats(from: Int, to: Int): Stats {
        if (size == 0) return Stats()
        val a = from.coerceIn(0, size - 1)
        val b = to.coerceIn(a, size - 1)
        var maxSpeed = 0.0
        var maxPower = Double.NaN
        for (k in a..b) {
            if (speedKmh[k] > maxSpeed) maxSpeed = speedKmh[k]
            val p = powerKw[k]
            if (!p.isNaN() && (maxPower.isNaN() || p > maxPower)) maxPower = p
        }
        return Stats(
            distanceM = distM[b] - distM[a],
            durationMs = axisMs[b] - axisMs[a],
            movingMs = cumMovingMs[b] - cumMovingMs[a],
            maxSpeedKmh = maxSpeed,
            ascentM = cumAscent[b] - cumAscent[a],
            descentM = cumDescent[b] - cumDescent[a],
            electricWh = delta(electricWh, a, b),
            fuelMl = delta(fuelMl, a, b),
            regenWh = delta(regenWh, a, b),
            maxPowerKw = if (maxPower.isNaN()) null else maxPower,
            batteryFromPct = firstValid(batteryPct, a, b),
            batteryToPct = lastValid(batteryPct, a, b),
            rangeFromKm = firstValid(rangeKm, a, b),
            rangeToKm = lastValid(rangeKm, a, b),
            fuelFromPct = settledFuel(a, b),
            fuelToPct = lastValid(fuelPct, a, b),
        )
    }

    /** The fuel gauge climbs slowly after filling up, so the highest value of the first minutes counts. */
    private fun settledFuel(a: Int, b: Int): Double? {
        var best: Double? = null
        var k = a
        while (k <= b && tMs[k] - tMs[a] <= GAUGE_SETTLE_MS) {
            val v = fuelPct[k]
            val seen = best
            if (!v.isNaN() && (seen == null || v > seen)) best = v
            k++
        }
        return best ?: firstValid(fuelPct, a, b)
    }

    /** What the car took in during [b]. */
    fun refill(b: Break): Refill {
        val i = b.afterIndex
        val start = breaks.lastOrNull { it.afterIndex < i }?.let { it.afterIndex + 1 } ?: 0
        val end = breaks.firstOrNull { it.afterIndex > i }?.afterIndex ?: (size - 1)
        return Refill(
            batteryFromPct = lastValid(batteryPct, start, i),
            batteryToPct = firstValid(batteryPct, i + 1, end),
            fuelFromPct = lastValid(fuelPct, start, i),
            fuelToPct = settledFuel(i + 1, end),
        )
    }

    /** From the start up to and including sample [index]. */
    fun before(index: Int): Stats = stats(0, index)

    /** From sample [index] to the end. */
    fun after(index: Int): Stats = stats(index, size - 1)

    fun total(): Stats = stats(0, size - 1)

    /** Index of the sample closest to the given point (used to jump when the route is tapped). */
    fun nearestIndex(latitude: Double, longitude: Double): Int {
        var best = 0
        var bestD = Double.MAX_VALUE
        for (k in 0 until size) {
            val dLat = lat[k] - latitude
            val dLon = (lon[k] - longitude) * kotlin.math.cos(Math.toRadians(latitude))
            val d = dLat * dLat + dLon * dLon
            if (d < bestD) {
                bestD = d
                best = k
            }
        }
        return best
    }

    /** Length of the drive axis in milliseconds (all breaks left out). */
    val axisLengthMs: Long get() = if (size == 0) 0L else axisMs[size - 1]

    /**
     * Index of the last sample whose drive-axis time is at or before [axis]. A slider that moves
     * along the drive axis uses this, so standing time (sampled less often) does not stretch it.
     */
    fun indexAtAxis(axis: Long): Int {
        if (size == 0) return 0
        var lo = 0
        var hi = size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (axisMs[mid] <= axis) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** The smoothed route, used to draw the line and to move the car along it. Built on first use. */
    val path: SmoothPath by lazy { SmoothPath(this) }

    /** The break that sits right after [index], if any. */
    fun breakAfter(index: Int): Break? = breaks.firstOrNull { it.afterIndex == index }

    companion object {
        const val DEFAULT_GAP_MS = 120_000L
        const val MOVING_KMH = 1.0
        private const val GAUGE_SETTLE_MS = 180_000L

        private fun firstValid(arr: DoubleArray, a: Int, b: Int): Double? {
            for (k in a..b) if (!arr[k].isNaN()) return arr[k]
            return null
        }

        private fun lastValid(arr: DoubleArray, a: Int, b: Int): Double? {
            for (k in b downTo a) if (!arr[k].isNaN()) return arr[k]
            return null
        }

        private fun delta(arr: DoubleArray, a: Int, b: Int): Double? {
            val x = firstValid(arr, a, b) ?: return null
            val y = lastValid(arr, a, b) ?: return null
            return y - x
        }
    }
}
