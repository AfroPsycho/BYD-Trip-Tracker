// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import io.github.afropsycho.bydtriptracker.core.nav.BotProtocol
import io.github.afropsycho.bydtriptracker.core.nav.ClusterCard
import io.github.afropsycho.bydtriptracker.core.nav.Json
import io.github.afropsycho.bydtriptracker.core.nav.Maneuver
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.OpenServices
import io.github.afropsycho.bydtriptracker.core.nav.Origin
import io.github.afropsycho.bydtriptracker.core.nav.Phrases
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.PlaceBook
import io.github.afropsycho.bydtriptracker.core.nav.PlaceChange
import io.github.afropsycho.bydtriptracker.core.nav.PlaceNames
import io.github.afropsycho.bydtriptracker.core.nav.Polyline
import io.github.afropsycho.bydtriptracker.core.nav.Progress
import io.github.afropsycho.bydtriptracker.core.nav.RouteStep
import io.github.afropsycho.bydtriptracker.core.nav.RouteStop
import io.github.afropsycho.bydtriptracker.core.nav.RouteTracker
import io.github.afropsycho.bydtriptracker.core.nav.SavedPlace
import io.github.afropsycho.bydtriptracker.core.nav.Stops
import io.github.afropsycho.bydtriptracker.core.nav.TargetEvent
import io.github.afropsycho.bydtriptracker.core.nav.TomTom
import io.github.afropsycho.bydtriptracker.core.nav.VoicePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {

    private val t0 = 1_700_000_000_000L

    /** A straight drive heading north at [kmh], one fix per second, starting at [startLat]. */
    private fun drive(
        startMs: Long,
        seconds: Int,
        kmh: Double,
        startLat: Double = 41.0,
        lon: Double = 29.0,
        altStart: Double? = null,
        altStep: Double = 0.0,
        withEnergy: Boolean = false,
    ): List<Fix> {
        val mps = kmh / 3.6
        val degPerM = 1.0 / 111_195.0
        val acc = DistanceAccumulator()
        return (0..seconds).map { s ->
            val lat = startLat + mps * s * degPerM
            val t = startMs + s * 1000L
            val d = acc.add(t, lat, lon, kmh)
            Fix(
                tMs = t, lat = lat, lon = lon,
                altM = altStart?.let { it + altStep * s },
                speedKmh = kmh, headingDeg = 0.0, accuracyM = 5.0, distM = d,
                batteryPct = if (withEnergy) 80.0 - s * 0.01 else null,
                electricWh = if (withEnergy) s * 5.0 else null,
                fuelMl = if (withEnergy) s * 1.0 else null,
                regenWh = if (withEnergy) s * 0.5 else null,
                powerKw = if (withEnergy) 10.0 + s else null,
            )
        }
    }

    // ---------- Geo ----------

    @Test
    fun haversineOneDegreeOfLatitude() {
        val d = Geo.distanceM(41.0, 29.0, 42.0, 29.0)
        assertEquals(111_195.0, d, 100.0)
    }

    @Test
    fun distanceIgnoresGpsWanderWhileStanding() {
        val acc = DistanceAccumulator()
        acc.add(t0, 41.0, 29.0, 0.0)
        acc.add(t0 + 1000, 41.0001, 29.0001, 0.0)
        acc.add(t0 + 2000, 41.0, 29.0002, 0.0)
        assertEquals(0.0, acc.totalM, 0.001)
    }

    @Test
    fun distanceCountsDriving() {
        val f = drive(t0, 100, 72.0)
        // 72 km/h = 20 m/s, 100 s -> 2000 m
        assertEquals(2000.0, f.last().distM, 15.0)
    }

    @Test
    fun distanceJumpIsReplacedBySpeedTimesTime() {
        val acc = DistanceAccumulator()
        acc.add(t0, 41.0, 29.0, 36.0)
        // 100 km in 1 s is impossible
        acc.add(t0 + 1000, 41.9, 29.0, 36.0)
        assertEquals(10.0, acc.totalM, 0.01)
    }

    // ---------- Altitude ----------

    @Test
    fun altitudeGainIgnoresSmallWobble() {
        val raw = DoubleArray(100) { 100.0 + if (it % 2 == 0) 1.0 else -1.0 }
        val (asc, desc) = Altitude.cumulativeGainLoss(Altitude.smooth(raw))
        assertEquals(0.0, asc.last(), 0.001)
        assertEquals(0.0, desc.last(), 0.001)
    }

    @Test
    fun altitudeGainAndLossOnRealClimb() {
        val up = DoubleArray(60) { 100.0 + it * 1.0 }
        val down = DoubleArray(60) { 159.0 - it * 1.0 }
        val (asc, desc) = Altitude.cumulativeGainLoss(Altitude.smooth(up + down))
        assertEquals(59.0, asc.last(), 6.0)
        assertEquals(59.0, desc.last(), 6.0)
    }

    @Test
    fun altitudeAllMissingStaysNaN() {
        val s = Altitude.smooth(DoubleArray(5) { Double.NaN })
        assertTrue(s.all { it.isNaN() })
    }

    @Test
    fun altitudeSmoothFillsLeadingGap() {
        val raw = doubleArrayOf(Double.NaN, Double.NaN, 10.0, 10.0, 10.0)
        val s = Altitude.smooth(raw)
        assertTrue(s.none { it.isNaN() })
        assertEquals(10.0, s[0], 0.001)
    }

    // ---------- Stats ----------

    @Test
    fun avgSpeedAndRates() {
        val s = Stats(distanceM = 100_000.0, durationMs = 3_600_000, electricWh = 15_000.0, fuelMl = 5_000.0)
        assertEquals(100.0, s.avgSpeedKmh, 0.001)
        assertEquals(15.0, s.electricKwhPer100Km!!, 0.001)
        assertEquals(5.0, s.fuelLPer100Km!!, 0.001)
    }

    @Test
    fun ratesAreNullForTinyDistanceOrNoData() {
        assertNull(Stats(distanceM = 100.0, electricWh = 50.0).electricKwhPer100Km)
        assertNull(Stats(distanceM = 10_000.0).electricKwhPer100Km)
        assertNull(Stats(distanceM = 10_000.0).fuelLPer100Km)
    }

    @Test
    fun statsPlusSumsAndMaxes() {
        val a = Stats(distanceM = 1000.0, durationMs = 60_000, maxSpeedKmh = 80.0, electricWh = 100.0, maxPowerKw = 30.0)
        val b = Stats(distanceM = 2000.0, durationMs = 120_000, maxSpeedKmh = 120.0, electricWh = null, fuelMl = 50.0, maxPowerKw = 20.0)
        val c = a + b
        assertEquals(3000.0, c.distanceM, 0.001)
        assertEquals(180_000L, c.durationMs)
        assertEquals(120.0, c.maxSpeedKmh, 0.001)
        assertEquals(100.0, c.electricWh!!, 0.001)
        assertEquals(50.0, c.fuelMl!!, 0.001)
        assertEquals(30.0, c.maxPowerKw!!, 0.001)
        assertNull(c.regenWh)
    }

    @Test
    fun costNullWithoutData() {
        assertNull(Cost.of(Stats(distanceM = 1000.0), 5.0, 40.0))
        assertNull(Cost.of(Stats(electricWh = 1000.0), 0.0, 0.0))
    }

    @Test
    fun costAddsElectricAndFuel() {
        val c = Cost.of(Stats(electricWh = 10_000.0, fuelMl = 2_000.0), 5.0, 40.0)!!
        assertEquals(10 * 5.0 + 2 * 40.0, c, 0.001)
    }

    // ---------- Timeline ----------

    @Test
    fun timelineEmpty() {
        val t = Timeline(emptyList())
        assertTrue(t.isEmpty)
        assertEquals(0.0, t.total().distanceM, 0.0)
    }

    @Test
    fun beforeAndAfterSumToTotal() {
        val t = Timeline(listOf(drive(t0, 600, 90.0, withEnergy = true)))
        val total = t.total()
        for (idx in listOf(0, 1, 100, 300, 599, 600)) {
            val b = t.before(idx)
            val a = t.after(idx)
            assertEquals("dist at $idx", total.distanceM, b.distanceM + a.distanceM, 0.01)
            assertEquals("time at $idx", total.durationMs, b.durationMs + a.durationMs)
            assertEquals("elec at $idx", total.electricWh!!, b.electricWh!! + a.electricWh!!, 0.01)
            assertEquals("fuel at $idx", total.fuelMl!!, b.fuelMl!! + a.fuelMl!!, 0.01)
            assertEquals("regen at $idx", total.regenWh!!, b.regenWh!! + a.regenWh!!, 0.01)
        }
    }

    @Test
    fun rangeStatsAreBetweenTwoHandles() {
        val t = Timeline(listOf(drive(t0, 600, 90.0, withEnergy = true)))
        val before = t.stats(0, 100)
        val middle = t.stats(100, 400)
        val after = t.stats(400, 600)
        assertEquals(t.total().distanceM, before.distanceM + middle.distanceM + after.distanceM, 0.01)
        assertEquals(300_000L, middle.durationMs)
        assertEquals(300 * 5.0, middle.electricWh!!, 0.01)
    }

    @Test
    fun maxSpeedAndPowerOnlyWithinRange() {
        val fixes = drive(t0, 10, 50.0, withEnergy = true).toMutableList()
        fixes[8] = fixes[8].copy(speedKmh = 130.0, powerKw = 99.0)
        val t = Timeline(listOf(fixes))
        assertEquals(130.0, t.stats(0, 10).maxSpeedKmh, 0.001)
        assertEquals(50.0, t.stats(0, 7).maxSpeedKmh, 0.001)
        assertEquals(99.0, t.stats(0, 10).maxPowerKw!!, 0.001)
        assertEquals(17.0, t.stats(0, 7).maxPowerKw!!, 0.001)
    }

    @Test
    fun noEnergyMeansNullNotZero() {
        val t = Timeline(listOf(drive(t0, 60, 60.0)))
        val s = t.total()
        assertNull(s.electricWh)
        assertNull(s.fuelMl)
        assertNull(s.regenWh)
        assertNull(s.maxPowerKw)
    }

    @Test
    fun indexAtAxisIsMonotonicAndClamped() {
        val (a, b) = twoSegments(60 * 60_000L)
        val t = Timeline(listOf(a, b))
        assertEquals(0, t.indexAtAxis(-5))
        assertEquals(0, t.indexAtAxis(0))
        assertEquals(t.size - 1, t.indexAtAxis(t.axisLengthMs + 99_999))
        var last = 0
        var x = 0L
        while (x <= t.axisLengthMs) {
            val i = t.indexAtAxis(x)
            assertTrue(i >= last)
            assertTrue(t.axisMs[i] <= x)
            last = i
            x += 7_000
        }
    }

    @Test
    fun nearestIndexFindsClosestPoint() {
        val f = drive(t0, 100, 72.0)
        val t = Timeline(listOf(f))
        assertEquals(50, t.nearestIndex(f[50].lat + 0.000001, f[50].lon))
        assertEquals(0, t.nearestIndex(40.0, 29.0))
        assertEquals(100, t.nearestIndex(42.0, 29.0))
    }

    // ---------- Merged journeys ----------

    private fun twoSegments(gapMs: Long, withEnergy: Boolean = true): Pair<List<Fix>, List<Fix>> {
        val a = drive(t0, 300, 90.0, withEnergy = withEnergy)
        val b = drive(a.last().tMs + gapMs, 200, 60.0, startLat = a.last().lat, withEnergy = withEnergy)
        return a to b
    }

    @Test
    fun mergedTimelineSumsSegments() {
        val (a, b) = twoSegments(2 * 3_600_000L)
        val ta = Timeline(listOf(a)).total()
        val tb = Timeline(listOf(b)).total()
        val tm = Timeline(listOf(a, b))
        val total = tm.total()
        assertEquals(ta.distanceM + tb.distanceM, total.distanceM, 0.5)
        assertEquals(ta.electricWh!! + tb.electricWh!!, total.electricWh!!, 0.01)
        assertEquals(ta.fuelMl!! + tb.fuelMl!!, total.fuelMl!!, 0.01)
        assertEquals(ta.regenWh!! + tb.regenWh!!, total.regenWh!!, 0.01)
        assertEquals(maxOf(ta.maxSpeedKmh, tb.maxSpeedKmh), total.maxSpeedKmh, 0.001)
    }

    @Test
    fun breakTimeDoesNotCountAsDrivingTime() {
        val (a, b) = twoSegments(2 * 3_600_000L)
        val tm = Timeline(listOf(a, b))
        assertEquals(500_000L, tm.total().durationMs)
        // two hours of break would otherwise give a very low average
        assertTrue(tm.total().avgSpeedKmh > 60.0)
    }

    @Test
    fun breakIsReportedBetweenSegments() {
        val (a, b) = twoSegments(30 * 60_000L)
        val tm = Timeline(listOf(a, b))
        assertEquals(1, tm.breaks.size)
        val br = tm.breaks[0]
        assertTrue(br.betweenSegments)
        assertEquals(300, br.afterIndex)
        assertEquals(30 * 60_000L, br.durationMs)
        assertNotNull(tm.breakAfter(300))
        assertNull(tm.breakAfter(10))
        assertEquals(0, tm.segmentOf[300])
        assertEquals(1, tm.segmentOf[301])
    }

    @Test
    fun cumulativeValuesDoNotJumpBackAtSegmentBoundary() {
        val (a, b) = twoSegments(10 * 60_000L)
        val tm = Timeline(listOf(a, b))
        for (i in 1 until tm.size) {
            assertTrue("dist $i", tm.distM[i] >= tm.distM[i - 1] - 1e-9)
            assertTrue("elec $i", tm.electricWh[i] >= tm.electricWh[i - 1] - 1e-9)
            assertTrue("axis $i", tm.axisMs[i] >= tm.axisMs[i - 1])
        }
    }

    @Test
    fun beforeAfterWorkAcrossABreak() {
        val (a, b) = twoSegments(45 * 60_000L)
        val tm = Timeline(listOf(a, b))
        val total = tm.total()
        for (idx in listOf(0, 299, 300, 301, 350, tm.size - 1)) {
            val x = tm.before(idx)
            val y = tm.after(idx)
            assertEquals("dist $idx", total.distanceM, x.distanceM + y.distanceM, 0.01)
            assertEquals("time $idx", total.durationMs, x.durationMs + y.durationMs)
        }
    }

    @Test
    fun segmentsGivenOutOfOrderAreStillSortedWithinThemselves() {
        val f = drive(t0, 20, 50.0).reversed()
        val t = Timeline(listOf(f))
        for (i in 1 until t.size) assertTrue(t.tMs[i] > t.tMs[i - 1])
    }

    @Test
    fun longHoleInsideOneSegmentIsABreakToo() {
        val f = drive(t0, 100, 60.0).toMutableList()
        val shifted = f.mapIndexed { i, x -> if (i > 50) x.copy(tMs = x.tMs + 10 * 60_000L) else x }
        val t = Timeline(listOf(shifted))
        assertEquals(1, t.breaks.size)
        assertFalse(t.breaks[0].betweenSegments)
    }

    @Test
    fun ascentAcrossSegmentsAdds() {
        val a = drive(t0, 120, 50.0, altStart = 100.0, altStep = 0.5)
        val b = drive(a.last().tMs + 600_000, 120, 50.0, startLat = a.last().lat, altStart = 160.0, altStep = 0.5)
        val sa = Timeline(listOf(a)).total().ascentM
        val sb = Timeline(listOf(b)).total().ascentM
        val sm = Timeline(listOf(a, b)).total().ascentM
        assertEquals(sa + sb, sm, 0.5)
        assertTrue(sm > 100.0)
    }

    // ---------- TripDetector ----------

    @Test
    fun detectorStartsAfterThreeSecondsAboveFive() {
        val d = TripDetector()
        assertEquals(TripEvent.None, d.onFix(t0, 20.0))
        assertEquals(TripEvent.None, d.onFix(t0 + 2000, 20.0))
        val e = d.onFix(t0 + 3000, 20.0)
        assertEquals(TripEvent.Start(t0), e)
        assertEquals(TripDetector.State.RECORDING, d.state)
    }

    @Test
    fun detectorIgnoresShortBlips() {
        val d = TripDetector()
        d.onFix(t0, 20.0)
        d.onFix(t0 + 1000, 0.0)
        d.onFix(t0 + 2000, 20.0)
        assertEquals(TripEvent.None, d.onFix(t0 + 4000, 20.0))
        assertEquals(TripDetector.State.IDLE, d.state)
    }

    @Test
    fun detectorEndsAfterTenMinutesStill() {
        val d = TripDetector()
        d.onFix(t0, 30.0)
        d.onFix(t0 + 3000, 30.0)
        val stop = t0 + 60_000
        assertEquals(TripEvent.None, d.onFix(stop, 0.0))
        assertEquals(TripEvent.None, d.onFix(stop + 9 * 60_000, 0.0))
        assertEquals(TripEvent.End(stop), d.onFix(stop + 10 * 60_000, 0.0))
        assertEquals(TripDetector.State.IDLE, d.state)
    }

    @Test
    fun detectorStillTimerResetsWhenMovingAgain() {
        val d = TripDetector()
        d.onFix(t0, 30.0)
        d.onFix(t0 + 3000, 30.0)
        d.onFix(t0 + 10_000, 0.0)
        d.onFix(t0 + 5 * 60_000, 0.0)
        d.onFix(t0 + 6 * 60_000, 15.0)
        assertEquals(TripEvent.None, d.onFix(t0 + 14 * 60_000, 0.0))
        assertEquals(TripDetector.State.RECORDING, d.state)
    }

    @Test
    fun detectorEndsWhenFixesStopArriving() {
        val d = TripDetector()
        d.onFix(t0, 30.0)
        d.onFix(t0 + 3000, 30.0)
        assertEquals(TripEvent.None, d.endIfSilent(t0 + 4 * 60_000, t0 + 3000))
        assertEquals(TripEvent.End(t0 + 3000), d.endIfSilent(t0 + 20 * 60_000, t0 + 3000))
    }

    @Test
    fun resumeRecordingKeepsOpenTripOpen() {
        val d = TripDetector()
        d.resumeRecording()
        assertEquals(TripDetector.State.RECORDING, d.state)
        assertEquals(TripEvent.None, d.onFix(t0, 40.0))
    }

    // ---------- The recording pipeline, simulated the way the Recorder uses these pieces ----------

    /** Runs fixes through detector, accumulator and sampling like the Recorder does and returns the stored trip. */
    private fun simulate(
        speeds: List<Pair<Int, Double>>,
        cfg: DetectorConfig = DetectorConfig(),
    ): Triple<List<Fix>, List<TripEvent>, Double> {
        val detector = TripDetector(cfg)
        val acc = DistanceAccumulator()
        val stored = ArrayList<Fix>()
        val events = ArrayList<TripEvent>()
        val pre = ArrayList<Triple<Long, Double, Double>>()
        var lat = 41.0
        var t = t0
        var lastStored = -1L
        var trip: List<Fix> = emptyList()
        for ((secs, kmh) in speeds) {
            repeat(secs) {
                t += 1000
                lat += kmh / 3.6 / 111_195.0
                val ev = detector.onFix(t, kmh)
                if (detector.state == TripDetector.State.IDLE && ev !is TripEvent.End) pre.add(Triple(t, lat, kmh))
                if (ev is TripEvent.Start) {
                    acc.reset()
                    lastStored = -1
                    for ((pt, plat, pk) in pre.filter { it.first >= ev.fromMs }) {
                        val d = acc.add(pt, plat, 29.0, pk)
                        if (SamplingPolicy.shouldStore(lastStored, pt, pk)) {
                            stored.add(Fix(pt, plat, 29.0, null, pk, null, 5.0, d))
                            lastStored = pt
                        }
                    }
                    pre.clear()
                    events.add(ev)
                } else if (ev is TripEvent.End) {
                    events.add(ev)
                    trip = SamplingPolicy.trimTrailingStill(stored)
                    stored.clear()
                } else if (detector.state == TripDetector.State.RECORDING && ev == TripEvent.None && stored.isNotEmpty()) {
                    val d = acc.add(t, lat, 29.0, kmh)
                    if (SamplingPolicy.shouldStore(lastStored, t, kmh)) {
                        stored.add(Fix(t, lat, 29.0, null, kmh, null, 5.0, d))
                        lastStored = t
                    }
                }
            }
        }
        return Triple(trip, events, acc.totalM)
    }

    @Test
    fun pipelineRecordsDriveAndDropsTheStillTail() {
        // 10 s standing, 5 min at 72 km/h (6 km), then 15 min standing.
        val (trip, events, _) = simulate(listOf(10 to 0.0, 300 to 72.0, 900 to 0.0))
        assertEquals(2, events.size)
        assertTrue(events[0] is TripEvent.Start)
        assertTrue(events[1] is TripEvent.End)
        val s = Timeline(listOf(trip)).total()
        assertEquals(6000.0, s.distanceM, 150.0)
        assertEquals(72.0, s.maxSpeedKmh, 0.01)
        // the 10+ minute still tail is cut to a few seconds
        assertTrue("tail kept: ${trip.last().tMs - trip.first().tMs}", trip.last().tMs - trip.first().tMs < 320_000)
    }

    @Test
    fun pipelineKeepsOneTripAcrossAShortStop() {
        // drive, 4 minute stop (shorter than the 10 minute limit), drive again, then a long stop
        val (trip, events, _) = simulate(listOf(120 to 50.0, 240 to 0.0, 120 to 50.0, 900 to 0.0))
        assertEquals(2, events.size)
        val t = Timeline(listOf(trip))
        assertEquals(2 * 120 * 50 / 3.6, t.total().distanceM, 200.0)
    }

    @Test
    fun pipelineIgnoresATinyShuffle() {
        // 6 seconds at 8 km/h is a start, but under 50 m the Recorder discards the trip
        val (trip, _, total) = simulate(listOf(6 to 8.0, 900 to 0.0))
        val distance = trip.lastOrNull()?.distM ?: total
        assertTrue("distance $distance", distance < 50.0)
    }

    // ---------- Sampling ----------

    @Test
    fun samplingRates() {
        assertTrue(SamplingPolicy.shouldStore(-1, t0, 0.0))
        assertTrue(SamplingPolicy.shouldStore(t0, t0 + 1000, 50.0))
        assertFalse(SamplingPolicy.shouldStore(t0, t0 + 500, 50.0))
        assertFalse(SamplingPolicy.shouldStore(t0, t0 + 5000, 0.0))
        assertTrue(SamplingPolicy.shouldStore(t0, t0 + 10_000, 0.0))
    }

    @Test
    fun trimKeepsOnlyShortStillTail() {
        val moving = drive(t0, 60, 50.0)
        val last = moving.last()
        val still = (1..600).map { s ->
            last.copy(tMs = last.tMs + s * 1000L, speedKmh = 0.0)
        }
        val trimmed = SamplingPolicy.trimTrailingStill(moving + still)
        assertEquals(last.tMs + 10_000L, trimmed.last().tMs)
        assertTrue(SamplingPolicy.trimTrailingStill(still).isEmpty())
    }

    // ---------- Short stops ----------

    private val min = 60_000L

    /** Parked at 0 in segment 7, the car on until [untilMs], told every two seconds. */
    private fun parkedWithCarOn(untilMs: Long) = ShortStop().apply {
        power(-2_000, true)
        parked(7, 0)
        for (t in 0..untilMs step 2_000) power(t, true)
    }

    @Test
    fun shortStopWithCarOnContinuesTheDrive() {
        assertEquals(7L, parkedWithCarOn(5 * min).continued(5 * min, 5 * min, 15 * min))
        assertEquals(7L, parkedWithCarOn(15 * min).continued(15 * min, 15 * min, 15 * min))
    }

    @Test
    fun longStopOrSettingOffDoesNotContinue() {
        assertNull(parkedWithCarOn(16 * min).continued(16 * min, 16 * min, 15 * min))
        assertNull(parkedWithCarOn(min).continued(min, min, 0))
    }

    @Test
    fun switchingTheCarOffEndsTheTripForGood() {
        val s = parkedWithCarOn(min)
        s.power(min + 1_000, false)
        s.power(min + 3_000, true)
        assertNull(s.continued(min + 4_000, min + 4_000, 15 * min))
    }

    @Test
    fun sleepingHeadUnitCountsAsSwitchedOff() {
        val s = parkedWithCarOn(min)
        assertNull(s.continued(4 * min, 4 * min, 15 * min))
        s.power(4 * min, true)
        assertNull(s.continued(4 * min, 4 * min, 15 * min))
    }

    @Test
    fun withoutPowerSignalNothingIsMerged() {
        val s = ShortStop()
        s.parked(7, 0)
        s.power(1_000, null)
        assertNull(s.continued(min, min, 15 * min))
    }

    @Test
    fun powerLevelDecoding() {
        assertEquals(listOf(false, false, true, true, null, null), listOf(0.0, 1.0, 2.0, 3.0, 65535.0, null).map { VehicleDecode.carOn(it) })
        assertTrue(VehicleReading(carOn = true).isEmpty)
    }

    // ---------- Merge suggester ----------

    private fun brief(id: Long, startMin: Long, endMin: Long, sLat: Double, eLat: Double) =
        JourneyBrief(id, t0 + startMin * 60_000, t0 + endMin * 60_000, sLat, 29.0, eLat, 29.0)

    @Test
    fun suggestsNeighboursCloseInTimeAndPlace() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val b = brief(2, 90, 150, 41.5001, 42.0)
        val c = brief(3, 200, 260, 45.0, 45.5)
        val s = Merge.suggest(listOf(c, a, b))
        assertEquals(1, s.size)
        assertEquals(1L, s[0].firstId)
        assertEquals(2L, s[0].secondId)
        assertEquals(30 * 60_000L, s[0].gapMs)
    }

    @Test
    fun noSuggestionWhenTooFarInTime() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val b = brief(2, 60 + 5 * 60, 400, 41.5, 42.0)
        assertTrue(Merge.suggest(listOf(a, b)).isEmpty())
    }

    @Test
    fun noSuggestionWhenSecondStartsFarAway() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val b = brief(2, 70, 100, 41.6, 42.0)
        assertTrue(Merge.suggest(listOf(a, b)).isEmpty())
    }

    @Test
    fun noSuggestionForOverlap() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val b = brief(2, 30, 100, 41.5, 42.0)
        assertTrue(Merge.suggest(listOf(a, b)).isEmpty())
    }

    @Test
    fun warningsForLongGapAndFarJump() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val ok = brief(2, 90, 120, 41.5, 42.0)
        assertTrue(Merge.warnings(a, ok).isEmpty())

        val late = brief(3, 60 + 25 * 60, 2000, 41.5, 42.0)
        assertEquals(listOf(MergeWarning.GAP_OVER_24H), Merge.warnings(a, late))

        val far = brief(4, 90, 120, 41.6, 42.0)
        assertEquals(listOf(MergeWarning.FAR_APART), Merge.warnings(a, far))

        val overlap = brief(5, 30, 120, 41.5, 42.0)
        assertTrue(Merge.warnings(a, overlap).contains(MergeWarning.OVERLAP))
    }

    @Test
    fun warningsForSelectionIgnoreInputOrder() {
        val a = brief(1, 0, 60, 41.0, 41.5)
        val b = brief(2, 90, 120, 41.5, 42.0)
        val c = brief(3, 130, 180, 43.0, 43.5)
        assertEquals(setOf(MergeWarning.FAR_APART), Merge.warningsFor(listOf(c, a, b)))
    }

    // ---------- Gear ----------

    @Test
    fun tripStartsInDAndEndsInP() {
        val d = TripDetector()
        assertEquals(TripEvent.None, d.onFix(t0, 0.0, Gear.P))
        assertEquals(TripEvent.Start(t0 + 1000), d.onFix(t0 + 1000, 0.0, Gear.D))
        assertEquals(TripEvent.None, d.onFix(t0 + 60_000, 50.0, Gear.D))
        assertEquals(TripEvent.End(t0 + 61_000, parked = true), d.onFix(t0 + 61_000, 0.0, Gear.P))
        assertEquals(TripDetector.State.IDLE, d.state)
        assertEquals(TripEvent.None, d.onFix(t0 + 62_000, 0.0, Gear.P))
    }

    @Test
    fun reversingOutBelongsToTheTripButDoesNotStartIt() {
        val d = TripDetector()
        d.onFix(t0, 0.0, Gear.P)
        assertEquals(TripEvent.None, d.onFix(t0 + 1000, 0.0, Gear.R))
        assertEquals(TripEvent.None, d.onFix(t0 + 8000, 6.0, Gear.R))
        assertEquals(TripEvent.Start(t0 + 1000), d.onFix(t0 + 15_000, 0.0, Gear.D))
    }

    @Test
    fun redLightDoesNotEndATrip() {
        val d = TripDetector()
        d.onFix(t0, 0.0, Gear.D)
        for (s in 1..25 * 60) assertEquals(TripEvent.None, d.onFix(t0 + s * 1000L, 0.0, if (s % 90 < 45) Gear.N else Gear.D))
        val noGear = TripDetector()
        noGear.onFix(t0, 30.0)
        noGear.onFix(t0 + 3000, 30.0)
        for (s in 4..5 * 60) assertEquals(TripEvent.None, noGear.onFix(t0 + s * 1000L, 0.0))
    }

    @Test
    fun manualStopDoesNotRestartWhileStillInD() {
        val d = TripDetector()
        d.onFix(t0, 0.0, Gear.D)
        d.manualStop()
        assertEquals(TripEvent.None, d.onFix(t0 + 1000, 40.0, Gear.D))
        assertEquals(TripEvent.None, d.onFix(t0 + 60_000, 40.0, Gear.D))
        d.onFix(t0 + 70_000, 0.0, Gear.P)
        assertTrue(d.onFix(t0 + 80_000, 0.0, Gear.D) is TripEvent.Start)
    }

    @Test
    fun manualStartInParkIsNotEndedByThatPark() {
        val d = TripDetector()
        d.manualStart()
        assertEquals(TripEvent.None, d.onFix(t0, 0.0, Gear.P))
        assertEquals(TripEvent.None, d.onFix(t0 + 1000, 0.0, Gear.D))
        assertTrue(d.onFix(t0 + 2000, 0.0, Gear.P) is TripEvent.End)
    }

    @Test
    fun aStuckParkSignalFallsBackToSpeed() {
        val d = TripDetector()
        var started = false
        for (s in 0..20) if (d.onFix(t0 + s * 1000L, 40.0, Gear.P) is TripEvent.Start) started = true
        assertTrue(d.gearBroken)
        assertTrue(started)
        assertEquals(TripEvent.None, d.onFix(t0 + 30_000, 0.0, Gear.P))
    }

    @Test
    fun losingTheGearSignalMidTripKeepsTheTrip() {
        val d = TripDetector()
        d.onFix(t0, 0.0, Gear.D)
        assertEquals(TripEvent.None, d.onFix(t0 + 1000, 0.0, null))
        assertEquals(TripDetector.State.RECORDING, d.state)
    }

    // ---------- Vehicle values ----------

    @Test
    fun fillerValuesAreDropped() {
        for (v in listOf(65535.0, 255.0, -1.0, -10011.0, -2147482648.0, Double.NaN)) {
            assertNull(VehicleDecode.speedKmh(v))
            assertNull(VehicleDecode.percent(v))
            assertNull(Gear.fromCode(v))
        }
        assertNull(VehicleDecode.rangeKm(65535.0))
        assertNull(VehicleDecode.energyWh(65535.0))
        assertNull(VehicleDecode.fuelMl(-1.0))
        assertNull(VehicleDecode.powerKw(-10011.0))
        assertEquals(135_100.0, VehicleDecode.energyWh(135.1)!!, 0.01)
        assertEquals(35_100.0, VehicleDecode.fuelMl(35.1)!!, 0.01)
        assertEquals(Gear.P, Gear.fromCode(1.0))
        assertEquals(Gear.D, Gear.fromCode(4.0))
        assertTrue(VehicleReading().isEmpty)
        assertFalse(VehicleReading(speedKmh = 0.0).isEmpty)
    }

    @Test
    fun counterCountsFromTheStartAndSurvivesAReset() {
        val c = CounterTracker(maxStep = 2000.0, maxDrop = 0.0)
        assertNull(c.update(null))
        assertEquals(0.0, c.update(35_100.0)!!, 0.001)
        assertEquals(100.0, c.update(35_200.0)!!, 0.001)
        assertEquals(100.0, c.update(null)!!, 0.001)
        assertEquals(100.0, c.update(0.0)!!, 0.001)
        assertEquals(200.0, c.update(100.0)!!, 0.001)
        assertEquals("impossible jump", 200.0, c.update(90_000.0)!!, 0.001)
        c.restore(500.0)
        assertEquals(500.0, c.update(90_100.0)!!, 0.001)
        assertEquals(600.0, c.update(90_200.0)!!, 0.001)
    }

    @Test
    fun netBatteryCounterMayGoBackALittle() {
        val c = CounterTracker(maxStep = 5000.0, maxDrop = 1000.0)
        c.update(10_000.0)
        c.update(10_500.0)
        assertEquals(300.0, c.update(10_300.0)!!, 0.001)
        assertEquals(300.0, c.update(0.0)!!, 0.001)
    }

    @Test
    fun chassisNumberIsHidden() {
        assertEquals(Redact.HIDDEN, Redact.value("getAutoVIN", "anything"))
        assertEquals(Redact.HIDDEN, Redact.value("getRealAutoVIN", "x"))
        assertEquals("id " + Redact.HIDDEN, Redact.value("getOther", "id ABCDE12345FGH6789"))
        assertEquals("19.0", Redact.value("getDrivingTimeValue", "19.0"))
        assertEquals("25340", Redact.value("getTotalMileageValue", "25340"))
    }

    @Test
    fun rangeAndBatteryFollowTheCursor() {
        val f = drive(t0, 100, 60.0).mapIndexed { i, x ->
            x.copy(batteryPct = 80.0 - i * 0.1, evRangeKm = 60.0 - i * 0.1, fuelRangeKm = 900.0)
        }
        val t = Timeline(listOf(f))
        assertEquals(960.0, t.before(50).rangeFromKm!!, 0.001)
        assertEquals(955.0, t.before(50).rangeToKm!!, 0.001)
        assertEquals(955.0, t.after(50).rangeFromKm!!, 0.001)
        assertEquals(950.0, t.total().rangeToKm!!, 0.001)
        assertEquals(75.0, t.before(50).batteryToPct!!, 0.001)
        assertNull(Timeline(listOf(drive(t0, 10, 60.0))).total().rangeFromKm)
    }

    // ---------- Smooth path ----------

    @Test
    fun carMovesEvenlyBetweenSamples() {
        val t = Timeline(listOf(drive(t0, 60, 120.0)))
        var last = t.path.at(0.0)
        var x = 16.0
        while (x <= t.axisLengthMs) {
            val p = t.path.at(x)
            // 120 km/h for 16 ms is 0.53 m
            assertEquals("at $x", 0.533, Geo.distanceM(last.lat, last.lon, p.lat, p.lon), 0.08)
            assertEquals(0.0, (p.headingDeg + 180) % 360 - 180, 0.5)
            last = p
            x += 16.0
        }
    }

    @Test
    fun smoothingReducesSidewaysNoiseAndKeepsTheEnds() {
        val f = drive(t0, 100, 100.0).mapIndexed { i, x -> x.copy(lon = 29.0 + if (i % 2 == 0) 0.00004 else -0.00004) }
        val t = Timeline(listOf(f))
        for (i in 5..95) assertEquals(29.0, t.path.lon[i], 0.000012)
        assertEquals(f.first().lon, t.path.lon[0], 0.0)
        assertEquals(f.last().lat, t.path.lat[100], 0.0)
    }

    @Test
    fun carStaysPutAtAStandstillAndKeepsItsHeading() {
        val a = drive(t0, 30, 50.0)
        val stop = (1..5).map { a.last().copy(tMs = a.last().tMs + it * 10_000L, speedKmh = 0.0) }
        val t = Timeline(listOf(a + stop))
        val p = t.path.at(55_000.0)
        assertTrue(Geo.distanceM(p.lat, p.lon, a.last().lat, a.last().lon) < 0.5)
        assertEquals(0.0, p.headingDeg, 0.5)
        // never drives past the stop and back
        for (x in 28_000..45_000 step 100) assertTrue(t.path.at(x.toDouble()).lat <= a.last().lat + 1e-6)
    }

    @Test
    fun carDoesNotGlideAcrossABreak() {
        val (a, b) = twoSegments(60 * 60_000L)
        val far = b.map { it.copy(lat = it.lat + 0.5) }
        val t = Timeline(listOf(a, far))
        val p = t.path.at(t.axisMs[300].toDouble())
        val d = minOf(
            Geo.distanceM(p.lat, p.lon, a.last().lat, a.last().lon),
            Geo.distanceM(p.lat, p.lon, far.first().lat, far.first().lon),
        )
        assertTrue(d < 1.0)
    }

    // ---------- Used and gained electricity ----------

    @Test
    fun usedAndGainedAreShownApartWhenTheNetIsZero() {
        val m = EnergyMeter()
        var t = 0L
        var counter = 100_000.0
        // 30 kW out for 10 minutes (5 kWh), then 30 kW back for 10 minutes. The counter moves in 100 Wh steps.
        for (sign in listOf(1, -1)) for (i in 1..1200) {
            t += 500
            counter += sign * 30_000.0 * 0.5 / 3600
            m.update(t, Math.floor(counter / 100) * 100, sign * 30.0)
        }
        val s = Stats(electricWh = m.netWh, regenWh = m.gainedWh)
        assertEquals(0.0, s.electricWh!!, 110.0)
        assertEquals(5000.0, s.regenWh!!, 110.0)
        assertEquals(5000.0, s.spentWh!!, 210.0)
    }

    @Test
    fun gainedStaysUnknownWithoutPower() {
        val m = EnergyMeter()
        m.update(0, 1000.0, null)
        m.update(500, 1100.0, null)
        assertEquals(100.0, m.netWh!!, 0.001)
        assertNull(m.gainedWh)
        assertNull(Stats(electricWh = 100.0).spentWh)
    }

    @Test
    fun silenceIsNotCountedAsGain() {
        val m = EnergyMeter()
        m.update(0, null, -36.0)
        m.update(3_600_000, null, -36.0)
        assertEquals(30.0, m.gainedWh!!, 0.001)
        m.restore(500.0, 200.0)
        m.update(3_601_000, 1000.0, 0.0)
        assertEquals(500.0, m.netWh!!, 0.001)
        assertEquals(200.0, m.gainedWh!!, 0.001)
    }

    // ---------- Charging and filling up ----------

    private val tank = Tank(batteryKwh = 18.3, fuelL = 60.0)

    @Test
    fun breakShowsWhatWasTakenIn() {
        val (a, b) = twoSegments(60 * 60_000L)
        val before = a.map { it.copy(batteryPct = 23.0, fuelPct = 40.0) }
        // The fuel gauge needs a while to climb.
        val after = b.mapIndexed { i, f -> f.copy(batteryPct = 75.0, fuelPct = if (i < 30) 40.0 + i else 70.0) }
        val t = Timeline(listOf(before, after))
        val r = t.refill(t.breaks[0])
        assertEquals(52.0, r.chargedPct!!, 0.001)
        assertEquals(9516.0, r.chargedWh(tank)!!, 0.1)
        assertEquals(18_000.0, r.fuelMl(tank)!!, 0.1)
        assertEquals(9.516 * 5 + 18 * 50, Cost.of(r, tank, 5.0, 50.0)!!, 0.01)
        assertNull(Cost.of(r, tank, 0.0, 0.0))
    }

    @Test
    fun plainBreakTakesInNothing() {
        val (a, b) = twoSegments(60 * 60_000L)
        val t = Timeline(listOf(a.map { it.copy(batteryPct = 50.0, fuelPct = 40.0) }, b.map { it.copy(batteryPct = 51.0, fuelPct = 42.0) }))
        assertTrue(t.refill(t.breaks[0]).isEmpty)
        val none = Timeline(listOf(a.map { it.copy(batteryPct = null) }, b.map { it.copy(batteryPct = null) }))
        assertTrue(none.refill(none.breaks[0]).isEmpty)
    }

    // ---------- Navigation ----------

    private val degPerM = 1.0 / 111_195.0
    private val kx = Math.cos(Math.toRadians(41.0))

    /** 2 km north, right turn, 1 km east. */
    private fun route(): NavRoute {
        val lat = DoubleArray(31) { if (it <= 20) 41.0 + it * 100 * degPerM else 41.0 + 2000 * degPerM }
        val lon = DoubleArray(31) { if (it <= 20) 29.0 else 29.0 + (it - 20) * 100 * degPerM / kx }
        return NavRoute(
            lat, lon,
            listOf(
                RouteStep(0.0, 0.0, Maneuver.DEPART),
                RouteStep(2000.0, 120.0, Maneuver.RIGHT, "Atatürk Caddesi"),
                RouteStep(3000.0, 220.0, Maneuver.ARRIVE),
            ),
            220.0, Place("Hedef", "", lat[30], lon[30]),
        )
    }

    private fun north(m: Double) = 41.0 + m * degPerM
    private fun east(m: Double) = 29.0 + m * degPerM / kx

    @Test
    fun trackerFollowsTheRouteToTheEnd() {
        val r = route()
        assertEquals(3000.0, r.lengthM, 5.0)
        val t = RouteTracker(r)
        var p = t.onPosition(0, north(500.0), east(8.0), 5.0, 60.0)
        assertEquals(500.0, p.alongM, 2.0)
        assertEquals(Maneuver.RIGHT, p.next!!.maneuver)
        assertEquals(1500.0, p.nextInM, 3.0)
        assertEquals(190.0, p.remainingS, 1.0)
        p = t.onPosition(60_000, north(1900.0), 29.0, 5.0, 60.0)
        p = t.onPosition(70_000, north(2000.0), east(100.0), 5.0, 40.0)
        assertEquals(Maneuver.ARRIVE, p.next!!.maneuver)
        assertFalse(p.arrived)
        p = t.onPosition(90_000, north(2000.0), east(980.0), 5.0, 20.0)
        assertTrue(p.arrived)
    }

    @Test
    fun missedTurnIsNoticedWithinSecondsButNoiseIsNot() {
        val t = RouteTracker(route())
        t.onPosition(0, north(1950.0), 29.0, 5.0, 50.0)
        assertFalse(t.onPosition(1000, north(1960.0), east(70.0), 5.0, 50.0).offRoute)
        assertFalse(t.onPosition(2000, north(1970.0), 29.0, 5.0, 50.0).offRoute)
        var off = -1
        for (s in 3..15) if (off < 0 && t.onPosition(s * 1000L, north(1970.0 + (s - 2) * 15.0), 29.0, 5.0, 54.0).offRoute) off = s
        assertTrue("noticed at $off", off in 5..10)
    }

    @Test
    fun drivingBackIsLeavingTheRoute() {
        val t = RouteTracker(route())
        t.onPosition(0, north(1000.0), 29.0, 5.0, 50.0)
        var off = false
        for (s in 1..15) off = t.onPosition(s * 1000L, north(1000.0 - s * 14.0), 29.0, 5.0, 50.0).offRoute || off
        assertTrue(off)
    }

    @Test
    fun tunnelMovesOnByDrivenDistance() {
        val t = RouteTracker(route())
        t.onPosition(0, north(1000.0), 29.0, 5.0, 72.0)
        var p = t.advance(0.0)
        repeat(10) { p = t.advance(20.0) }
        assertEquals(1200.0, p.alongM, 2.0)
        assertEquals(north(1200.0), p.lat, 1e-5)
    }

    @Test
    fun voiceSpeaksThreeTimesPerTurn() {
        val t = RouteTracker(route())
        val v = VoicePlan(Phrases(turkish = true))
        val said = ArrayList<Pair<Int, String>>()
        for (m in 0..1990 step 10) v.next(t.onPosition(m * 72L, north(m.toDouble()), 29.0, 5.0, 50.0), 50.0)?.let { said.add(m to it.text) }
        assertEquals(3, said.size)
        assertEquals("550 metre sonra sağa dönün, Atatürk Caddesi.", said[0].second)
        assertEquals("200 metre sonra sağa dönün, Atatürk Caddesi.", said[1].second)
        assertEquals("Sağa dönün, Atatürk Caddesi.", said[2].second)
    }

    @Test
    fun phrasesInBothLanguages() {
        val tr = Phrases(true)
        val en = Phrases(false)
        val r = RouteStep(0.0, 0.0, Maneuver.ROUNDABOUT, exit = 2)
        val l = RouteStep(0.0, 0.0, Maneuver.LEFT)
        assertEquals("1,5 kilometre sonra dönel kavşakta ikinci çıkıştan çıkın. Ardından sola dönün.", tr.sentence(r, 1480.0, l).text)
        assertEquals("At the roundabout take the second exit.", en.sentence(r, null, null).text)
        assertEquals("In 1 kilometre, turn left.", en.sentence(l, 1010.0, null).text)
        assertEquals("80 metre", tr.spokenDistance(78.0))
    }

    @Test
    fun polylineDecodes() {
        val (la, lo) = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(listOf(38.5, 40.7, 43.252), la.toList())
        assertEquals(listOf(-120.2, -120.95, -126.453), lo.toList())
    }

    private val target = Place("Hedef", "", 41.02, 29.0)

    @Test
    fun jsonReadsWhatIsThereAndForgivesWhatIsNot() {
        val j = Json.parse("""{"a":[1,2.5,{"b":"\u015ei\u015fli \"x\""}],"t":true,"n":null}""")
        assertEquals("Şişli \"x\"", j["a"][2]["b"].text)
        assertEquals(2.5, j["a"][1].number!!, 0.0)
        assertTrue(j["t"].isTrue)
        assertEquals("", j["n"]["x"][4].text)
        assertEquals("a\"b", Json.parse(Json.quote("a\"b")).text)
        try {
            Json.parse("<html>")
            org.junit.Assert.fail()
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun tomTomRouteIsRead() {
        val r = TomTom.parseRoute(
            """{"routes":[{"summary":{"lengthInMeters":2224,"travelTimeInSeconds":180},
            "legs":[{"points":[{"latitude":41.0,"longitude":29.0},{"latitude":41.01,"longitude":29.0},{"latitude":41.02,"longitude":29.0}]}],
            "guidance":{"instructions":[
            {"routeOffsetInMeters":0,"travelTimeInSeconds":0,"pointIndex":0,"maneuver":"DEPART"},
            {"routeOffsetInMeters":1112,"travelTimeInSeconds":90,"pointIndex":1,"maneuver":"ROUNDABOUT_RIGHT","roundaboutExitNumber":"2","street":"Moda Cd."},
            {"routeOffsetInMeters":1500,"travelTimeInSeconds":120,"maneuver":"FOLLOW"},
            {"routeOffsetInMeters":2224,"travelTimeInSeconds":180,"pointIndex":2,"maneuver":"ARRIVE"}]}}]}""",
            listOf(target),
        )!!
        assertEquals(listOf(Maneuver.DEPART, Maneuver.ROUNDABOUT, Maneuver.ARRIVE), r.steps.map { it.maneuver })
        assertEquals(2, r.steps[1].exit)
        assertEquals("Moda Cd.", r.steps[1].road)
        assertEquals(1112.0, r.steps[1].offsetM, 2.0)
        assertEquals(null, TomTom.parseRoute("""{"routes":[]}""", listOf(target)))
    }

    @Test
    fun tomTomSearchIsRead() {
        val s = TomTom.parseSuggest(
            """{"results":[{"type":"poi","title":"Cevahir","subtitles":["Şişli","İstanbul"],"distanceInMeters":900,
            "more":{"operation":"details","pathParameters":{"type":"pois","id":"ab_1"}}},{"type":"discoverAction","title":"x"}]}""",
        )
        assertEquals(1, s.size)
        assertEquals("pois/ab_1", s[0].ref)
        assertEquals("Şişli, İstanbul", s[0].detail)
        val p = TomTom.parseDetails(
            """{"position":{"coordinates":[29.1,41.1]},"accessPoints":[{"position":{"coordinates":[29.2,41.2]},"preferredRouting":true}]}""", s[0],
        )!!
        assertEquals(41.2, p.lat, 0.0)
        assertEquals(29.1, TomTom.parseDetails("""{"position":{"coordinates":[29.1,41.1]}}""", s[0])!!.lon, 0.0)
    }

    @Test
    fun openRouteIsRead() {
        val r = OpenServices.parseRoute(
            """{"trip":{"summary":{"time":200,"length":3},"legs":[{"shape":"_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI","maneuvers":[
            {"type":1,"time":80,"begin_shape_index":0},
            {"type":10,"time":120,"begin_shape_index":1,"street_names":["Bağdat Caddesi"]},
            {"type":4,"time":0,"begin_shape_index":2}]}]}}""",
            listOf(target),
        )!!
        assertEquals(38.5, r.lat[0], 1e-6)
        assertEquals(listOf(0.0, 80.0, 200.0), r.steps.map { it.offsetS })
        assertEquals(Maneuver.RIGHT, r.steps[1].maneuver)
        assertEquals("Bağdat Caddesi", r.steps[1].road)
        assertEquals(r.lengthM, r.steps[2].offsetM, 0.1)
    }

    @Test
    fun openSearchIsReadAndRequestsUseDots() {
        val s = OpenServices.parseSearch(
            """{"features":[{"properties":{"name":"Şişli","city":"İstanbul","state":"İstanbul"},"geometry":{"coordinates":[28.98,41.06]}}]}""", 41.0, 29.0,
        )
        assertEquals("İstanbul", s[0].detail)
        assertEquals(41.06, s[0].place!!.lat, 0.0)
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("tr", "TR"))
            val from = Origin(41.5, 29.5, -10.0)
            assertTrue(TomTom.route("k", from, listOf(target)).url.contains("/41.500000,29.500000:41.020000,29.000000/json?key=k"))
            assertTrue(TomTom.route("k", from, listOf(target)).url.endsWith("vehicleHeading=350"))
            assertTrue(OpenServices.route(from, listOf(target)).body!!.contains("\"lat\":41.500000"))
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    @Test
    fun missedTurnIsSeenByDirectionWithinThreeSeconds() {
        for (kmh in listOf(30.0, 50.0, 90.0)) {
            val t = RouteTracker(route())
            val v = kmh / 3.6
            t.onPosition(0, north(2000.0 - v), 29.0, 5.0, kmh, 0.0)
            var off = -1
            var frozen = false
            for (s in 1..8) {
                val p = t.onPosition(s * 1000L, north(2000.0 + v * (s - 0.5)), 29.0, 5.0, kmh, 0.0)
                if (v * (s - 0.5) > 14.5 && p.onLine) frozen = true
                if (off < 0 && p.offRoute) off = s
            }
            // The corner is passed at half a second.
            assertTrue("$kmh km/h noticed at $off", off in 1..(if (kmh < 40) 5 else 3))
            assertFalse(frozen)
        }
    }

    @Test
    fun aRouteThatCrossesItselfIsFollowedInOrder() {
        // Over a bridge, three times right, and under it: the two parts cross at 300 m, a kilometre of driving apart.
        val corners = listOf(0.0 to 0.0, 0.0 to 600.0, 200.0 to 600.0, 200.0 to 300.0, -400.0 to 300.0)
        val r = NavRoute(
            DoubleArray(5) { north(corners[it].second) }, DoubleArray(5) { east(corners[it].first) },
            listOf(
                RouteStep(0.0, 0.0, Maneuver.DEPART), RouteStep(600.0, 40.0, Maneuver.RIGHT), RouteStep(800.0, 55.0, Maneuver.RIGHT),
                RouteStep(1100.0, 75.0, Maneuver.RIGHT), RouteStep(1700.0, 115.0, Maneuver.ARRIVE),
            ),
            115.0, Place("Hedef", "", north(300.0), east(-400.0)),
        )
        for (heading in listOf(0.0, null)) {
            val t = RouteTracker(r)
            for (m in 0..590 step 10) {
                val p = t.onPosition(m * 72L, north(m.toDouble()), east(4.0), 5.0, 50.0, heading)
                assertEquals(m.toDouble(), p.alongM, 3.0)
                assertFalse(p.offRoute)
            }
        }
    }

    @Test
    fun theCarIsNotHeldAtAMissedTurn() {
        // Slowly past the corner: the route still fits, but the car must not stand still on it.
        val t = RouteTracker(route())
        for (m in listOf(1900, 1925, 1950, 1975, 1992)) assertTrue("at $m", t.onPosition(m * 100L, north(m.toDouble()), east(3.0), 5.0, 25.0, 0.0).onRoad)
        for (m in listOf(2009, 2013, 2020, 2030)) assertFalse("at $m", t.onPosition(m * 100L, north(m.toDouble()), east(3.0), 5.0, 25.0, 0.0).onRoad)
        // Taken: on the line again.
        val u = RouteTracker(route())
        u.onPosition(0, north(1980.0), 29.0, 5.0, 25.0, 5.0)
        assertTrue(u.onPosition(4_000, north(1999.0), east(25.0), 5.0, 25.0, 88.0).onRoad)
    }

    // ---------- how it was driven, parked and paid ----------

    private fun style(vararg speeds: Double) = DriveStyle.of(LongArray(speeds.size) { it * 1000L }, doubleArrayOf(*speeds))

    @Test
    fun hardBrakingAndAcceleratingAreCountedOnce() {
        // 60 to 0 in four seconds is 4.2 m/s², 0 to 60 in five is 3.3.
        assertEquals(DriveStyle(1, 1), style(0.0, 12.0, 24.0, 36.0, 48.0, 60.0, 60.0, 60.0, 45.0, 30.0, 15.0, 0.0, 0.0, 0.0))
        // Ordinary town driving: 50 to 0 in eight seconds, and back.
        assertEquals(DriveStyle(0, 0), style(50.0, 44.0, 38.0, 32.0, 25.0, 19.0, 13.0, 6.0, 0.0, 6.0, 12.0, 18.0, 25.0, 31.0, 38.0, 44.0, 50.0))
        // One wrong speed is not braking, and nothing is made up across a hole.
        assertEquals(DriveStyle(0, 0), style(50.0, 50.0, 45.0, 50.0, 50.0))
        assertEquals(DriveStyle(0, 0), DriveStyle.of(longArrayOf(0, 1000, 2000, 60_000, 61_000, 62_000), doubleArrayOf(90.0, 90.0, 90.0, 0.0, 0.0, 0.0)))
    }

    @Test
    fun scoreComparesShortAndLongDrives() {
        assertEquals(100, DriveStyle(0, 0).score(5_000.0))
        assertEquals(84, DriveStyle(1, 1).score(4_000.0))
        assertEquals(92, DriveStyle(1, 1).score(20_000.0))
        assertEquals(0, DriveStyle(20, 0).score(10_000.0))
        assertNull(DriveStyle(0, 0).score(500.0))
    }

    @Test
    fun parkingLosesPerHour() {
        val h = 3_600_000L
        val a = Parking.of(0, 10 * h, 60.0, 57.0, true)!!
        val b = Parking.of(0, 2 * h, 57.0, 58.0, true)!!
        assertEquals(0.3, a.lostPct / a.hours, 1e-9)
        // Weighted by time, and one per cent up is the gauge.
        assertEquals(3.0 / 12, Parking.lostPctPerHour(listOf(a, b))!!, 1e-9)
        assertNull(Parking.of(0, 10 * h, 60.0, 90.0, true))
        assertNull(Parking.of(0, h / 3, 60.0, 59.0, true))
        assertNull(Parking.of(0, h, null, 59.0, true))
        assertNull(Parking.lostPctPerHour(emptyList()))
    }

    @Test
    fun electricityFromTwoPlacesMixes() {
        val p = BatteryPrice(listOf(Charge(200, 50.0, 100.0, 10.0), Charge(100, 20.0, 80.0, 2.0)), 2.0)
        assertEquals(2.0, p.at(50), 1e-9)
        assertEquals(2.0, p.at(150), 1e-9)
        assertEquals(6.0, p.at(200), 1e-9)
        // A price not entered changes nothing, and without any there is none.
        assertEquals(3.0, BatteryPrice(listOf(Charge(1, 10.0, 90.0, 0.0)), 3.0).at(5), 1e-9)
        assertEquals(0.0, BatteryPrice(emptyList(), 0.0).at(5), 1e-9)
        assertEquals(8.0, BatteryPrice(listOf(Charge(1, 10.0, 90.0, 8.0)), 0.0).at(5), 1e-9)
    }

    @Test
    fun periodsFollowTheCalendar() {
        val z = java.util.TimeZone.getTimeZone("Europe/Istanbul")
        fun ms(y: Int, m: Int, d: Int, h: Int = 0) = java.util.GregorianCalendar(z).apply { clear(); set(y, m - 1, d, h, 0) }.timeInMillis
        // A Saturday.
        val now = ms(2027, 1, 2, 15)
        assertEquals(listOf(ms(2026, 12, 31), ms(2027, 1, 1), ms(2027, 1, 2)), Span.DAY.last(3, now, z))
        assertEquals(listOf(ms(2026, 12, 21), ms(2026, 12, 28)), Span.WEEK.last(2, now, z))
        assertEquals(listOf(ms(2026, 11, 1), ms(2026, 12, 1), ms(2027, 1, 1)), Span.MONTH.last(3, now, z))
        assertEquals(ms(2026, 12, 28), Span.WEEK.startOf(ms(2027, 1, 3, 23), z))
        assertEquals(ms(2026, 12, 28), Span.WEEK.startOf(ms(2026, 12, 28), z))
    }

    @Test
    fun thriftCountsBothKindsOfEnergy() {
        assertEquals(15.0 + 2 * 8.9, Thrift.kwhPer100(Stats(distanceM = 100_000.0, electricWh = 15_000.0, fuelMl = 2_000.0))!!, 1e-9)
        assertNull(Thrift.kwhPer100(Stats(distanceM = 5_000.0, electricWh = 100.0, fuelMl = 0.0)))
        assertNull(Thrift.kwhPer100(Stats(distanceM = 50_000.0)))
    }

    @Test
    fun savedPlaceNearby() {
        val b = PlaceBook().put("Ev", 41.0, 29.0).put("İş", 41.01, 29.0)
        assertEquals("Ev", b.near(41.001, 29.0, 200.0)?.name)
        assertEquals("İş", b.near(41.009, 29.0, 200.0)?.name)
        assertNull(b.near(41.005, 29.0, 200.0))
    }

    @Test
    fun theSenderOfADestinationIsRead() {
        val a = BotProtocol.parseSync("""{"rev":1,"target":{"id":"x","stops":[{"name":"Yer","lat":41,"lon":29}],"fromStart":false,"from":"Misafir"}}""")
        assertEquals("Misafir", a.target!!.from)
        assertEquals("", BotProtocol.parseSync("""{"rev":1,"target":{"id":"x","stops":[{"name":"Yer"}]}}""").target!!.from)
    }

    @Test
    fun takingTheTurnIsNotLeavingTheRoute() {
        val t = RouteTracker(route())
        // A wide right turn: the direction lags behind the road and the corner is cut.
        val drive = listOf(
            Triple(1960.0, 0.0, 0.0), Triple(1980.0, 1.0, 5.0), Triple(1992.0, 6.0, 40.0),
            Triple(1996.0, 16.0, 75.0), Triple(1998.0, 28.0, 88.0), Triple(2000.0, 42.0, 90.0),
        )
        for ((i, d) in drive.withIndex()) {
            val p = t.onPosition(i * 1000L, north(d.first), east(d.second), 5.0, 40.0, d.third)
            assertFalse("at $i", p.offRoute)
            assertTrue("at $i", p.onLine)
        }
    }

    @Test
    fun routeMayBeginAheadOfTheCar() {
        val t = RouteTracker(route(), slackM = 60.0)
        assertTrue(t.fits(north(-50.0), 29.0, 5.0, 60.0, 0.0))
        assertFalse(t.fits(north(-50.0), 29.0, 5.0, 60.0, 180.0))
        assertFalse(t.fits(north(500.0), east(200.0), 5.0, 60.0, 90.0))
        assertFalse(t.onPosition(0, north(-50.0), 29.0, 5.0, 60.0, 0.0).offRoute)
        assertFalse(t.onPosition(1000, north(-34.0), 29.0, 5.0, 60.0, 0.0).offRoute)
        assertFalse(t.onPosition(2000, north(-17.0), 29.0, 5.0, 60.0, 0.0).offRoute)
        val p = t.onPosition(3000, north(10.0), 29.0, 5.0, 60.0, 0.0)
        assertTrue(p.onLine)
        assertEquals(10.0, p.alongM, 1.0)
    }

    @Test
    fun drivenPartOfTheRoute() {
        val r = route()
        val a = r.part(0.0, 250.0)
        assertEquals(4, a.lat.size)
        assertEquals(north(250.0), a.lat.last(), 1e-6)
        assertEquals(29.0, r.part(2500.0, 2500.0).lon[0], 0.01)
    }

    @Test
    fun whatIsPreparedIsWhatIsSaid() {
        val t = RouteTracker(route())
        val v = VoicePlan(Phrases(turkish = true))
        val prepared = HashSet<String>()
        val said = ArrayList<String>()
        for (m in 0..1990 step 10) {
            val p = t.onPosition(m * 72L, north(m.toDouble()), 29.0, 5.0, 50.0, 0.0)
            v.next(p, 50.0)?.let { said.add(it.text) }
            v.upcoming(p, 50.0)?.let { prepared.add(it.text) }
        }
        assertEquals(3, said.size)
        assertTrue("$prepared / $said", prepared.containsAll(said))
    }

    @Test
    fun shortRoadNamesAreSpokenInFull() {
        val s = Phrases(true).sentence(RouteStep(0.0, 0.0, Maneuver.RIGHT, "Bağdat Cd."), 200.0, RouteStep(0.0, 0.0, Maneuver.LEFT))
        assertEquals(listOf("200 metre sonra sağa dönün,", "Bağdat Caddesi.", "Ardından sola dönün."), s.parts)
    }

    // ---------- Stops, saved places, Telegram ----------

    /** 1 km north to a stop, back the same way for 500 m, then 1 km east. */
    private fun outAndBack(): NavRoute {
        val n = (0..10).map { it * 100.0 } + (10 downTo 5).map { it * 100.0 }
        val lat = DoubleArray(27) { if (it < 17) north(n[it]) else north(500.0) }
        val lon = DoubleArray(27) { if (it < 17) 29.0 else east((it - 16) * 100.0) }
        return NavRoute(
            lat, lon,
            listOf(
                RouteStep(0.0, 0.0, Maneuver.DEPART), RouteStep(1500.0, 100.0, Maneuver.LEFT), RouteStep(2500.0, 200.0, Maneuver.ARRIVE),
            ),
            200.0, Place("B", "", lat[26], lon[26]), listOf(RouteStop(Place("A", "", lat[10], lon[10]), 1000.0)),
        )
    }

    @Test
    fun aStopWhereTheRouteTurnsBackIsReachedOnceAndNotMissed() {
        val r = outAndBack()
        assertEquals(2500.0, r.lengthM, 2.0)
        val t = RouteTracker(r)
        val v = VoicePlan(Phrases(true))
        val said = ArrayList<String>()
        var ms = 0L
        fun drive(m: Double, heading: Double, kmh: Double = 36.0): Progress {
            ms += 1000
            // Beside the line and a little unsteady, as GPS is.
            val side = if ((ms / 1000) % 2 == 0L) 6.0 else -4.0
            val p = if (m <= 1000) t.onPosition(ms, north(m), east(side), 5.0, kmh, heading)
            else if (m <= 1500) t.onPosition(ms, north(2000 - m), east(side), 5.0, kmh, heading)
            else t.onPosition(ms, north(500 + side), east(m - 1500), 5.0, kmh, heading)
            assertFalse("off at $m", p.offRoute)
            v.next(p, kmh)?.let { said.add(it.text) }
            return p
        }
        var p = drive(0.0, 0.0)
        assertEquals(Maneuver.WAYPOINT, p.next!!.maneuver)
        for (m in 10..960 step 10) {
            p = drive(m.toDouble(), 0.0)
            assertEquals(0, p.stopsDone)
            assertEquals(1000.0 - m, p.toStopM, 2.0)
        }
        for (m in 970..1000 step 10) p = drive(m.toDouble(), 0.0)
        assertEquals(1, p.stopsDone)
        assertFalse(p.arrived)
        // Parked at the stop: the direction means nothing.
        repeat(5) { p = t.onPosition(ms + 1000, north(995.0), 29.0, 5.0, 0.0, null); ms += 1000 }
        assertFalse(p.offRoute)
        for (m in 1010..1490 step 10) p = drive(m.toDouble(), 180.0)
        assertEquals(1490.0, p.alongM, 3.0)
        assertEquals(1, p.stopsDone)
        for (m in 1500..2490 step 10) p = drive(m.toDouble(), 90.0)
        assertTrue(p.arrived)
        assertTrue("$said", said.any { it.contains("durağa varacaksınız") } && said.any { it.contains("sola dönün") })
    }

    @Test
    fun drivingPastAStopWithoutReachingItIsNoticed() {
        val t = RouteTracker(outAndBack())
        var p = t.onPosition(0, north(400.0), 29.0, 5.0, 50.0, 0.0)
        // Turns off 500 m before the stop, onto the road that comes after it.
        for (s in 1..12) p = t.onPosition(s * 1000L, north(500.0), east(s * 14.0), 5.0, 50.0, 90.0)
        assertTrue(p.offRoute)
        assertEquals(0, p.stopsDone)
    }

    @Test
    fun aTunnelDoesNotSkipAStop() {
        val t = RouteTracker(outAndBack())
        t.onPosition(0, north(900.0), 29.0, 5.0, 50.0, 0.0)
        assertEquals(0, t.advance(50.0).stopsDone)
        assertEquals(1, t.advance(60.0).stopsDone)
        assertEquals(1100.0, t.advance(100.0).alongM, 2.0)
    }

    private val stopsAB = listOf(Place("A", "", 41.02, 29.0), Place("B", "", 41.02, 29.01))

    @Test
    fun routesWithStops() {
        val from = Origin(41.0, 29.0, null)
        assertTrue(TomTom.route("k", from, stopsAB).url.contains("/41.000000,29.000000:41.020000,29.000000:41.020000,29.010000/json"))
        assertTrue(OpenServices.route(from, stopsAB).body!!.contains("""{"lat":41.020000,"lon":29.000000},{"lat":41.020000,"lon":29.010000}]"""))
        val a = """{"latitude":41.0,"longitude":29.0},{"latitude":41.02,"longitude":29.0}"""
        val b = """{"latitude":41.02,"longitude":29.0},{"latitude":41.02,"longitude":29.01}"""
        val json = """{"routes":[{"summary":{"travelTimeInSeconds":300},"legs":[{"points":[$a]},{"points":[$b]}],"guidance":{"instructions":[
            {"maneuver":"DEPART","pointIndex":0,"travelTimeInSeconds":0},{"maneuver":"WAYPOINT_REACHED","pointIndex":1,"travelTimeInSeconds":150},
            {"maneuver":"ARRIVE","pointIndex":3,"travelTimeInSeconds":300}]}}]}"""
        val r = TomTom.parseRoute(json, stopsAB)!!
        assertEquals("A", r.via.single().place.name)
        assertEquals(2224.0, r.via.single().offsetM, 5.0)
        assertEquals(listOf(Maneuver.DEPART, Maneuver.WAYPOINT, Maneuver.ARRIVE), r.steps.map { it.maneuver })
        assertNull(TomTom.parseRoute(json, stopsAB + stopsAB))
    }

    @Test
    fun valhallaJoinsItsLegs() {
        // Two and two points in Google's line format with six digits.
        fun encode(vararg v: Double): String {
            val sb = StringBuilder()
            val last = longArrayOf(0, 0)
            for ((i, d) in v.withIndex()) {
                val e = Math.round(d * 1e6)
                var x = (e - last[i % 2]).let { if (it < 0) (it shl 1).inv() else it shl 1 }
                last[i % 2] = e
                while (x >= 0x20) { sb.append(((x and 0x1f or 0x20) + 63).toInt().toChar()); x = x shr 5 }
                sb.append((x + 63).toInt().toChar())
            }
            return sb.toString()
        }
        fun leg(shape: String) = """{"shape":${Json.quote(shape)},"maneuvers":[{"type":1,"time":100,"begin_shape_index":0},{"type":4,"time":0,"begin_shape_index":1}]}"""
        val json = """{"trip":{"summary":{"time":200},"legs":[${leg(encode(41.0, 29.0, 41.02, 29.0))},${leg(encode(41.02, 29.0, 41.02, 29.01))}]}}"""
        val r = OpenServices.parseRoute(json, stopsAB)!!
        assertEquals(2224.0, r.via.single().offsetM, 5.0)
        assertEquals(listOf(Maneuver.DEPART, Maneuver.WAYPOINT, Maneuver.ARRIVE), r.steps.map { it.maneuver })
        assertEquals(r.lengthM, r.steps.last().offsetM, 1.0)
    }

    @Test
    fun placeNames() {
        assertEquals("home", PlaceNames.id("Ev"))
        assertEquals("work", PlaceNames.id("İŞ YERİ"))
        assertEquals("serhatlar-cay", PlaceNames.id(" Serhatlar  Çay "))
        assertEquals("isik", PlaceNames.id("IŞIK"))
        assertEquals("", PlaceNames.id("!?"))
    }

    @Test
    fun placesStayTheSameOnBothSides() {
        var b = PlaceBook().put("Ev", 41.0, 29.0).put("Kafe", 41.1, 29.1)
        assertTrue(b.pending.isEmpty())
        b = b.pair()
        assertEquals(listOf(PlaceChange.Op.ADD, PlaceChange.Op.ADD), b.pending.map { it.op })
        val sent = b.pending.last().seq
        // Changed while the bot is answering.
        b = b.put("Kafe", 41.2, 29.2)
        b = b.synced(sent, 5, listOf(SavedPlace("home", "Evim", 40.0, 28.0), SavedPlace("kafe", "Kafe", 41.1, 29.1), SavedPlace("okul", "Okul", 41.3, 29.3)))
        assertEquals(listOf("Evim", "Kafe", "Okul"), b.places.map { it.name })
        assertEquals(41.2, b["kafe"]!!.lat, 0.0)
        assertEquals(1, b.pending.size)
        b = b.synced(b.pending.last().seq, 6, null)
        assertTrue(b.pending.isEmpty())
        assertEquals(41.2, b["kafe"]!!.lat, 0.0)
        b = b.rename("kafe", "Okul")
        assertEquals("a name in use is refused", 3, b.places.size)
        b = b.rename("kafe", "Pastane").delete("okul")
        assertEquals(listOf("home", "pastane"), b.places.map { it.id })
        assertEquals(listOf(PlaceChange.Op.DELETE, PlaceChange.Op.PUT, PlaceChange.Op.DELETE), b.pending.map { it.op })
        assertTrue(b.unpair().pending.isEmpty())
    }

    @Test
    fun talkingToTheBot() {
        assertEquals("https://bot.example.workers.dev", BotProtocol.address(" https://Bot.example.workers.dev/ "))
        assertNull(BotProtocol.address("bot"))
        assertNull(BotProtocol.address("evil.example/path"))
        val body = Json.parse(
            BotProtocol.sync(
                PlaceBook().pair().put("Ev \"1\"", 41.0, 29.0), listOf(TargetEvent("x", TargetEvent.Type.RECEIVED, dropped = 1)), 41.5 to 29.5, null,
            ),
        )
        assertEquals("put", body["changes"][0]["op"].text)
        assertEquals("Ev \"1\"", body["changes"][0]["name"].text)
        assertEquals("received", body["events"][0]["type"].text)
        assertEquals(41.5, body["here"]["lat"].number!!, 0.0)
        val a = BotProtocol.parseSync(
            """{"rev":7,"places":[{"id":"home","name":"Ev","lat":41,"lon":29}],"target":{"id":"T","stops":[{"name":"A","lat":41.1,"lon":29.1},{"name":"B"}],"fromStart":true},"locate":true}""",
        )
        assertEquals(7L, a.rev)
        assertEquals(1, a.places!!.size)
        assertNull(a.target!!.stops[1].lat)
        assertTrue(a.locate && a.target!!.fromStart)
        assertNull(BotProtocol.parseSync("""{"rev":7}""").target)
        assertTrue(runCatching { BotProtocol.parseSync("""{"error":"x"}""") }.isFailure)
    }

    @Test
    fun theStartOfASharedRouteIsLeftOutWhenTheCarIsThere() {
        assertEquals(1, Stops.withoutStart(stopsAB, true, 41.021, 29.0).size)
        assertEquals(2, Stops.withoutStart(stopsAB, true, 41.1, 29.0).size)
        assertEquals(2, Stops.withoutStart(stopsAB, false, 41.021, 29.0).size)
        assertEquals(stopsAB, Stops.fromJson(Stops.toJson(stopsAB)))
        assertTrue(Stops.fromJson("{").isEmpty())
    }

    @Test
    fun shownElectricityAddsUp() {
        val s = EnergyShown.of(Stats(electricWh = 3_140.0, regenWh = 1_960.0))!!
        assertEquals(-31, s.net)
        assertEquals(20, s.gained)
        assertEquals(-51, s.spent)
        val charged = EnergyShown.of(Stats(electricWh = -1_200.0, regenWh = 1_000.0))!!
        assertEquals(12, charged.net)
        assertEquals(0, charged.spent)
        assertNull(EnergyShown.of(Stats(electricWh = 100.0))!!.spent)
        assertNull(EnergyShown.of(Stats()))
        assertEquals(7.0, (Stats(evKm = 3.0) + Stats(evKm = 4.0, hevKm = 1.0)).evKm!!, 0.0)
    }

    @Test
    fun clusterCardTellsTheTurnAndTheArrival() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val turn = RouteStep(1_000.0, 60.0, Maneuver.ROUNDABOUT, "Deneme Yolu", 2)
        val p = Progress(0.0, 5_430.0, 290.0, turn, 253.0, null, false, false, true, 0, 0.0, 0.0)
        val k = ClusterCard.of(p, 50_000_000L, utc, true)
        assertEquals(listOf(11, 2, "Deneme Yolu", 250, "250 m", "5,4 km"), listOf(k.icon, k.exit, k.road, k.distanceM, k.distance, k.remaining))
        assertEquals("5 dk - 13:58", k.time)
        assertEquals("1 h 5 min - 14:58", ClusterCard.of(p.copy(remainingS = 3_900.0), 50_000_000L, utc, false).time)
        assertEquals(10, ClusterCard.of(p.copy(nextInM = 2.0), 0, utc, true).distanceM)
        // No arrow of a route that no longer holds.
        assertEquals(0 to "Yeni rota", ClusterCard.of(p.copy(offRoute = true), 0, utc, true).let { it.icon to it.road })
        assertEquals("-", ClusterCard.of(null, 0, utc, true).time)
    }
}
