// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.CounterTracker
import io.github.afropsycho.bydtriptracker.core.DistanceAccumulator
import io.github.afropsycho.bydtriptracker.core.EnergyMeter
import io.github.afropsycho.bydtriptracker.core.Fix
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.SamplingPolicy
import io.github.afropsycho.bydtriptracker.core.ShortStop
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.TripDetector
import io.github.afropsycho.bydtriptracker.core.TripEvent
import io.github.afropsycho.bydtriptracker.core.VehicleReading
import io.github.afropsycho.bydtriptracker.data.JourneyEntity
import io.github.afropsycho.bydtriptracker.data.MarkEntity
import io.github.afropsycho.bydtriptracker.data.SampleEntity
import io.github.afropsycho.bydtriptracker.data.SegmentEntity
import io.github.afropsycho.bydtriptracker.data.TripDao
import io.github.afropsycho.bydtriptracker.vehicle.VehicleProvider

/** One position reading, already converted from the platform's Location. The speed is the car's own when it gives one. */
data class GpsFix(
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    val altM: Double?,
    val speedKmh: Double,
    val headingDeg: Double?,
    val accuracyM: Double?,
)

/**
 * Turns GPS fixes and the car's numbers into stored trips. Not thread safe: the service calls every
 * function from one single-threaded dispatcher.
 *
 * [onFinished] is told the journey of every trip that ends while the recorder is running and is kept,
 * and the segment it carries on with when the car only stopped for a moment.
 */
class Recorder(
    private val dao: TripDao,
    private val prefs: Prefs,
    private val vehicle: VehicleProvider,
    /** Which start of the head unit this is. */
    private val boot: Int,
    private val onFinished: (journeyId: Long, continues: Long?) -> Unit,
) {
    private var detector = TripDetector(prefs.detectorConfig())
    private val acc = DistanceAccumulator()

    /** Everything stored (in memory) for the open segment. */
    private val current = ArrayList<Fix>()
    private val unsaved = ArrayList<Fix>()

    /** Fixes from before a trip starts, so the route begins where the car really set off. */
    private val prebuffer = ArrayDeque<GpsFix>()

    private var segment: SegmentEntity? = null

    /** When a trip started without a position yet: the moment on the uptime clock. */
    private var pendingSinceUptime = -1L

    private var lastStoredMs = -1L
    private var lastFlushMs = 0L
    private var lastTrailMs = 0L
    private var lastFix: GpsFix? = null
    private var lastFixUptime = 0L

    /** Last time anything (GPS or car) reported, on the uptime clock. */
    private var lastSignalUptime = 0L
    private var hold: GpsFix? = null
    private var maxSpeed = 0.0
    private var movingMs = 0L
    private var lastMovingCheckMs = -1L

    // The car's lifetime counters turned into "since this trip started".
    private val electric = EnergyMeter()
    private val fuel = CounterTracker(maxStep = 5_000.0, maxDrop = 0.0)

    private val evKm = CounterTracker(maxStep = 20.0, maxDrop = 0.0)
    private val hevKm = CounterTracker(maxStep = 20.0, maxDrop = 0.0)

    private val stop = ShortStop()

    /** The segment that the open trip carries on with. */
    private var continues: Long? = null

    val isRecording: Boolean get() = detector.state == TripDetector.State.RECORDING

    /** Now, on the clock of the GPS fixes; the head unit's own clock can be off by a lot after a boot. */
    private fun clock(): Long {
        val f = lastFix ?: return System.currentTimeMillis()
        return f.tMs + (SystemClock.elapsedRealtime() - lastFixUptime)
    }

    /** Call once when the service starts: carries on with, or closes, a trip that was left open. */
    suspend fun restore(nowMs: Long) {
        val open = dao.openSegment() ?: return
        val fixes = dao.samplesOf(open.id).map { it.toFix() }
        if (fixes.isEmpty()) {
            dao.deleteJourney(open.journeyId)
            return
        }
        segment = open
        current.clear()
        current.addAll(fixes)
        evKm.restore(open.evKm)
        hevKm.restore(open.hevKm)
        val last = fixes.last()
        val cfg = prefs.detectorConfig()
        if (nowMs - last.tMs < cfg.endStillMs) {
            // The head unit restarted within the limit: still the same trip, unless the car is in P.
            detector.resumeRecording()
            acc.restore(last.distM, last.lat, last.lon, last.tMs, last.speedKmh)
            lastStoredMs = last.tMs
            lastSignalUptime = SystemClock.elapsedRealtime()
            lastFlushMs = nowMs
            maxSpeed = fixes.maxOf { it.speedKmh }
            electric.restore(
                fixes.lastOrNull { it.electricWh != null }?.electricWh,
                fixes.lastOrNull { it.regenWh != null }?.regenWh,
            )
            fuel.restore(fixes.lastOrNull { it.fuelMl != null }?.fuelMl)
            publishTrail()
            publish(RecStatus.RECORDING)
        } else {
            finishSegment(parked = false, tell = false, byGear = false)
        }
    }

    fun reloadConfig() {
        val wasRecording = isRecording
        detector = TripDetector(prefs.detectorConfig())
        if (wasRecording) detector.resumeRecording()
    }

    /** A new position. [speedKmh] is null when the source has no speed (network positions). */
    suspend fun onGps(position: GpsFix, speedKmh: Double?) {
        val car = vehicle.read()
        val accuracy = position.accuracyM
        if (accuracy != null && accuracy > MAX_ACCURACY_M) {
            publish(status(), accuracy)
            return
        }
        val speed = car?.speedKmh ?: speedKmh ?: return
        val raw = position.copy(speedKmh = speed)

        // A stationary receiver wanders; keep the best position while the car is not moving.
        val held = hold
        val fix = if (speed < STILL_KMH && held != null && (held.accuracyM ?: 0.0) <= (accuracy ?: MAX_ACCURACY_M)) {
            raw.copy(lat = held.lat, lon = held.lon, accuracyM = held.accuracyM)
        } else {
            raw
        }
        hold = if (speed < STILL_KMH) fix else fix.copy(accuracyM = null)
        val before = lastFix
        val beforeUptime = lastFixUptime
        lastFix = fix
        lastFixUptime = SystemClock.elapsedRealtime()
        lastSignalUptime = lastFixUptime

        if (!isRecording) {
            prebuffer.addLast(fix)
            while (prebuffer.isNotEmpty() && fix.tMs - prebuffer.first().tMs > PREBUFFER_MS) prebuffer.removeFirst()
        }

        var added = false
        // The detector only measures durations, so it runs on the uptime clock, which never jumps.
        when (val ev = detector.onFix(lastFixUptime, speed, car?.gear)) {
            is TripEvent.Start -> {
                startTrip(lastFixUptime - ev.fromMs, car)
                added = segment != null
            }
            is TripEvent.End -> {
                endTrip(ev)
                return
            }
            TripEvent.None -> Unit
        }
        if (isRecording) {
            count(car)
            if (segment == null) {
                openPending(fix, before, beforeUptime)
            } else if (!added) {
                append(fix, car)
            }
            if (fix.tMs - lastFlushMs >= FLUSH_MS) flush(fix.tMs)
            if (fix.tMs - lastTrailMs >= TRAIL_MS) publishTrail()
        }
        publish(status(), accuracy)
    }

    /** Called about twice a second: starts and ends trips by gear even while GPS has nothing to say. */
    suspend fun onVehicle() {
        val car = vehicle.read() ?: return
        val uptime = SystemClock.elapsedRealtime()
        lastSignalUptime = uptime
        stop.power(uptime, car.carOn)
        // Without the car's speed, GPS drives the detector; only the gear is passed on here.
        val speed = car.speedKmh ?: lastFix?.speedKmh ?: 0.0
        when (val ev = detector.onFix(uptime, speed, car.gear)) {
            is TripEvent.Start -> startTrip(uptime - ev.fromMs, car)
            is TripEvent.End -> {
                endTrip(ev)
                return
            }
            TripEvent.None -> if (isRecording) count(car)
        }
        publish(status())
    }

    /** Called about every 30 seconds so a trip also ends when nothing reports any more. */
    suspend fun tick() {
        val now = clock()
        val ev = detector.endIfSilent(SystemClock.elapsedRealtime(), lastSignalUptime)
        if (ev is TripEvent.End) {
            endTrip(ev)
        } else if (isRecording && now - lastFlushMs >= FLUSH_MS) {
            flush(now)
        }
    }

    /** The person pressed "start now". */
    suspend fun manualStart() {
        if (isRecording) return
        detector.manualStart()
        // Started by hand: meant as a trip of its own.
        stop.clear()
        lastSignalUptime = SystemClock.elapsedRealtime()
        startTrip(0, vehicle.read())
        publish(status())
    }

    /** The person pressed "finish". */
    suspend fun manualStop() {
        if (!isRecording) return
        detector.manualStop()
        finishSegment(parked = true, tell = true, byGear = false)
        publish(RecStatus.WAITING)
    }

    /** The service is going away: save what is in memory but leave the trip open so it can resume. */
    suspend fun shutdown() {
        if (isRecording) flush(clock())
    }

    // ---------------------------------------------------------------------------------------

    private fun status() = if (isRecording) RecStatus.RECORDING else RecStatus.WAITING

    private fun count(car: VehicleReading?) {
        electric.update(SystemClock.elapsedRealtime(), car?.electricWhCounter, car?.powerKw)
        fuel.update(car?.fuelMlCounter)
        evKm.update(car?.evKmCounter)
        hevKm.update(car?.hevKmCounter)
    }

    /** [agoMs] is how long ago the trip really began. */
    private suspend fun startTrip(agoMs: Long, car: VehicleReading?) {
        current.clear()
        unsaved.clear()
        acc.reset()
        lastStoredMs = -1
        maxSpeed = 0.0
        movingMs = 0
        lastMovingCheckMs = -1
        electric.restore(null, null)
        fuel.restore(null)
        evKm.restore(null)
        hevKm.restore(null)
        count(car)
        val uptime = SystemClock.elapsedRealtime()
        continues = stop.continued(uptime, uptime - agoMs, prefs.autoMergeMinutes * 60_000L)

        val now = clock()
        val recent = prebuffer.lastOrNull()
        if (recent == null || now - recent.tMs > FRESH_MS) {
            // No position yet (garage, or GPS still starting up). The trip opens with the first one.
            pendingSinceUptime = SystemClock.elapsedRealtime() - agoMs.coerceIn(0, PREBUFFER_MS)
            prebuffer.clear()
            return
        }
        val seeds = prebuffer.filter { it.tMs >= now - agoMs - LEAD_IN_MS }.ifEmpty { listOf(recent) }
        prebuffer.clear()
        openSegment(seeds, car)
    }

    /**
     * The first position after a start without one. When the car is still near the place it was last
     * seen, the route begins there and not at the point where GPS woke up.
     */
    private suspend fun openPending(fix: GpsFix, before: GpsFix?, beforeUptime: Long) {
        val sinceMs = SystemClock.elapsedRealtime() - pendingSinceUptime
        val startMs = fix.tMs - sinceMs
        val seenThisBoot = before != null && beforeUptime > 0
        val parked = if (seenThisBoot) null else dao.lastClosedSegment()
        val lat = before?.lat ?: parked?.endLat
        val lon = before?.lon ?: parked?.endLon
        val near = lat != null && lon != null && Geo.distanceM(lat, lon, fix.lat, fix.lon) <= ANCHOR_M
        val seeds = if (near && sinceMs >= 1000) {
            listOf(fix.copy(tMs = startMs, lat = lat!!, lon = lon!!, altM = before?.altM, speedKmh = 0.0, headingDeg = null), fix)
        } else {
            listOf(fix)
        }
        pendingSinceUptime = -1
        openSegment(seeds, vehicle.read())
    }

    private suspend fun openSegment(seeds: List<GpsFix>, car: VehicleReading?) {
        val start = seeds.first()
        val journeyId = dao.insertJourney(JourneyEntity(createdMs = start.tMs))
        val seed = emptySegment(journeyId, start)
        val id = dao.insertSegment(seed)
        segment = seed.copy(id = id)
        lastFlushMs = seeds.last().tMs
        for (f in seeds) append(f, car)
        publishTrail()
    }

    private fun emptySegment(journeyId: Long, at: GpsFix) = SegmentEntity(
        journeyId = journeyId, startMs = at.tMs, endMs = at.tMs, open = true,
        distanceM = 0.0, durationMs = 0, movingMs = 0, maxSpeedKmh = 0.0, ascentM = 0.0, descentM = 0.0,
        startLat = at.lat, startLon = at.lon, endLat = at.lat, endLon = at.lon,
        electricWh = null, fuelMl = null, regenWh = null, maxPowerKw = null,
        batteryFromPct = null, batteryToPct = null, rangeFromKm = null, rangeToKm = null,
        fuelFromPct = null, fuelToPct = null, source = vehicle.name,
    )

    private fun append(g: GpsFix, car: VehicleReading?, force: Boolean = false) {
        val dist = acc.add(g.tMs, g.lat, g.lon, g.speedKmh)
        if (g.speedKmh > maxSpeed) maxSpeed = g.speedKmh
        if (lastMovingCheckMs >= 0 && g.speedKmh >= Timeline.MOVING_KMH) {
            movingMs += (g.tMs - lastMovingCheckMs).coerceIn(0, 5_000)
        }
        lastMovingCheckMs = g.tMs

        if (!force && !SamplingPolicy.shouldStore(lastStoredMs, g.tMs, g.speedKmh)) return
        val fix = Fix(
            tMs = g.tMs, lat = g.lat, lon = g.lon, altM = g.altM, speedKmh = g.speedKmh,
            headingDeg = g.headingDeg, accuracyM = g.accuracyM, distM = dist,
            batteryPct = car?.batteryPct, electricWh = electric.netWh, fuelMl = fuel.total,
            regenWh = electric.gainedWh, fuelPct = car?.fuelPct,
            powerKw = car?.powerKw, evRangeKm = car?.evRangeKm, fuelRangeKm = car?.fuelRangeKm,
            upMs = upOf(g.tMs), boot = boot,
        )
        current.add(fix)
        unsaved.add(fix)
        lastStoredMs = g.tMs
    }

    /** The uptime clock at a moment of the GPS clock. */
    private fun upOf(tMs: Long): Long = SystemClock.elapsedRealtime() - (clock() - tMs)

    /** Notes that something happened now. Without a trip it is not kept. */
    suspend fun mark(kind: String, strength: Double?) {
        val seg = segment ?: return
        dao.insertMark(MarkEntity(segmentId = seg.id, tMs = clock(), kind = kind, strength = strength))
    }

    private fun SegmentEntity.withStats(fixes: List<Fix>): SegmentEntity {
        val s = Timeline(listOf(fixes)).total()
        val last = fixes.last()
        return copy(
            endMs = last.tMs,
            distanceM = s.distanceM, durationMs = s.durationMs, movingMs = s.movingMs,
            maxSpeedKmh = s.maxSpeedKmh, ascentM = s.ascentM, descentM = s.descentM,
            endLat = last.lat, endLon = last.lon,
            electricWh = s.electricWh, fuelMl = s.fuelMl, regenWh = s.regenWh, maxPowerKw = s.maxPowerKw,
            batteryFromPct = s.batteryFromPct, batteryToPct = s.batteryToPct,
            rangeFromKm = s.rangeFromKm, rangeToKm = s.rangeToKm,
            fuelFromPct = s.fuelFromPct, fuelToPct = s.fuelToPct,
            evKm = this@Recorder.evKm.total, hevKm = this@Recorder.hevKm.total,
        )
    }

    private suspend fun flush(nowMs: Long) {
        val seg = segment ?: return
        if (unsaved.isNotEmpty()) {
            dao.insertSamples(unsaved.map { SampleEntity.from(seg.id, it) })
            unsaved.clear()
        }
        if (current.isNotEmpty()) {
            val updated = seg.withStats(current)
            dao.updateSegment(updated)
            segment = updated
        }
        lastFlushMs = nowMs
    }

    private suspend fun endTrip(ev: TripEvent.End) {
        finishSegment(parked = ev.parked, tell = true, byGear = ev.parked)
        publish(RecStatus.WAITING)
    }

    /**
     * Closes the open trip. When the driver ended it ([parked]) it is kept up to this moment;
     * otherwise the long standstill that ended it is cut off. [byGear]: it ended because of P.
     */
    private suspend fun finishSegment(parked: Boolean, tell: Boolean, byGear: Boolean) {
        pendingSinceUptime = -1
        val seg = segment
        if (seg != null) {
            val fix = lastFix
            val now = clock()
            // Not when GPS has been away for long: the last position could be far from here.
            if (parked && fix != null && now > lastStoredMs && now - fix.tMs < FRESH_MS) {
                val car = vehicle.read()
                count(car)
                append(fix.copy(tMs = now, speedKmh = 0.0), car, force = true)
            }
            flush(now)
            val kept = if (parked) current.toList() else SamplingPolicy.trimTrailingStill(current)
            val distance = kept.lastOrNull()?.distM ?: 0.0
            if (kept.isEmpty() || distance < MIN_TRIP_M) {
                dao.deleteJourney(seg.journeyId)
            } else {
                dao.deleteSamplesAfter(seg.id, kept.last().tMs)
                dao.updateSegment((segment ?: seg).withStats(kept).copy(open = false))
                // A drive too short to keep changes nothing: the one before it is still the last.
                if (byGear) stop.parked(seg.id, SystemClock.elapsedRealtime()) else stop.clear()
                if (tell) onFinished(seg.journeyId, continues)
            }
        }
        segment = null
        continues = null
        current.clear()
        unsaved.clear()
        prebuffer.clear()
        // The place it stands is where the next trip starts.
        lastFix?.let { prebuffer.addLast(it.copy(speedKmh = 0.0)) }
        RecorderState.setTrail(DoubleArray(0), DoubleArray(0))
    }

    private fun publishTrail() {
        val n = current.size
        val lat = DoubleArray(n) { current[it].lat }
        val lon = DoubleArray(n) { current[it].lon }
        RecorderState.setTrail(lat, lon)
        lastTrailMs = lastStoredMs
    }

    private fun publish(status: RecStatus, accuracyM: Double? = null) {
        val g = lastFix
        val car = vehicle.read()
        val ev = car?.evRangeKm
        val fuelRange = car?.fuelRangeKm
        RecorderState.update { old ->
            val recording = status == RecStatus.RECORDING
            old.copy(
                status = status,
                gpsAccuracyM = accuracyM?.toFloat() ?: old.gpsAccuracyM,
                lastFixUptimeMs = if (g != null) lastFixUptime else old.lastFixUptimeMs,
                lat = g?.lat ?: old.lat,
                lon = g?.lon ?: old.lon,
                speedKmh = car?.speedKmh ?: g?.speedKmh ?: old.speedKmh,
                altM = g?.altM ?: old.altM,
                headingDeg = g?.headingDeg ?: old.headingDeg,
                distanceM = if (recording) acc.totalM else 0.0,
                elapsedMs = if (recording) segment?.let { clock() - it.startMs } ?: 0 else 0,
                tripMovingMs = if (recording) movingMs else 0,
                maxSpeedKmh = if (recording) maxSpeed else 0.0,
                gear = car?.gear?.name,
                carOn = car?.carOn,
                batteryPct = car?.batteryPct,
                fuelPct = car?.fuelPct,
                rangeKm = if (ev == null && fuelRange == null) null else (ev ?: 0.0) + (fuelRange ?: 0.0),
                electricWh = if (recording) electric.netWh else null,
                gainedWh = if (recording) electric.gainedWh else null,
                fuelMl = if (recording) fuel.total else null,
                source = vehicle.name,
                vehicleData = car != null,
            )
        }
    }

    companion object {
        private const val MAX_ACCURACY_M = 50.0
        private const val STILL_KMH = 1.0
        private const val MIN_TRIP_M = 50.0
        private const val FLUSH_MS = 10_000L
        private const val TRAIL_MS = 2_000L

        /** How much is remembered from before a trip starts. */
        private const val PREBUFFER_MS = 120_000L

        /** The route begins this much before the start signal. */
        private const val LEAD_IN_MS = 5_000L
        private const val FRESH_MS = 10_000L

        /** A first position farther than this from the last known place does not belong to the same start. */
        private const val ANCHOR_M = 1_500.0
    }
}
