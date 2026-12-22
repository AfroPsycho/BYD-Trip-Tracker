// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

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

    // ---------- Export ----------

    @Test
    fun gpxHasOneTrackSegmentPerSegmentAndEscapesName() {
        val (a, b) = twoSegments(10 * 60_000L, withEnergy = false)
        val gpx = Gpx.write("A & B <trip>", listOf(a, b))
        assertTrue(gpx.contains("<name>A &amp; B &lt;trip&gt;</name>"))
        assertEquals(2, Regex("<trkseg>").findAll(gpx).count())
        assertEquals(a.size + b.size, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.contains("lat=\"41.0000000\""))
        assertFalse(gpx.contains("<ele>"))
    }

    @Test
    fun gpxWritesElevationWhenKnown() {
        val f = drive(t0, 5, 40.0, altStart = 123.4)
        assertTrue(Gpx.write("x", listOf(f)).contains("<ele>123.4</ele>"))
    }

    @Test
    fun csvHasHeaderAndEmptyCellsForMissingValues() {
        val t = Timeline(listOf(drive(t0, 3, 40.0)))
        val lines = Csv.write(t).trim().lines()
        assertEquals(Csv.HEADER, lines[0])
        assertEquals(5, lines.size)
        val cols = lines[1].split(',')
        assertEquals(Csv.HEADER.split(',').size, cols.size)
        assertEquals("", cols[3])
        assertEquals("", cols[7])
    }
}
