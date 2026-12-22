// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.DistanceAccumulator
import io.github.afropsycho.bydtriptracker.core.Fix
import io.github.afropsycho.bydtriptracker.core.SamplingPolicy
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.TripDetector
import io.github.afropsycho.bydtriptracker.core.TripEvent
import io.github.afropsycho.bydtriptracker.data.JourneyEntity
import io.github.afropsycho.bydtriptracker.data.SampleEntity
import io.github.afropsycho.bydtriptracker.data.SegmentEntity
import io.github.afropsycho.bydtriptracker.data.TripDao
import io.github.afropsycho.bydtriptracker.vehicle.VehicleProvider

/** One position reading, already converted from the platform's Location. */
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
 * Turns a stream of GPS fixes into stored trips. Not thread safe: the service calls every
 * function from one single-threaded dispatcher.
 */
class Recorder(
    private val dao: TripDao,
    private val prefs: Prefs,
    private val vehicle: VehicleProvider,
) {
    private var detector = TripDetector(prefs.detectorConfig())
    private val acc = DistanceAccumulator()

    /** Everything stored (in memory) for the open segment. */
    private val current = ArrayList<Fix>()
    private val unsaved = ArrayList<Fix>()
    private val prebuffer = ArrayDeque<GpsFix>()

    private var segment: SegmentEntity? = null
    private var lastStoredMs = -1L
    private var lastFlushMs = 0L
    private var lastFixMs = 0L
    private var lastRaw: GpsFix? = null
    private var holdLat = Double.NaN
    private var holdLon = Double.NaN
    private var maxSpeed = 0.0
    private var movingMs = 0L
    private var lastMovingCheckMs = -1L

    // Offsets that turn the car's absolute counters into "since this segment started".
    private var baseElectric: Double? = null
    private var baseFuel: Double? = null
    private var baseRegen: Double? = null
    private var rebaseTo: Fix? = null

    val isRecording: Boolean get() = detector.state == TripDetector.State.RECORDING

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
        val last = fixes.last()
        val cfg = prefs.detectorConfig()
        if (nowMs - last.tMs < cfg.endStillMs) {
            // Ignition went off and on again within the limit: still the same trip.
            detector.resumeRecording()
            acc.restore(last.distM, last.lat, last.lon, last.tMs, last.speedKmh)
            lastStoredMs = last.tMs
            lastFixMs = last.tMs
            lastFlushMs = nowMs
            maxSpeed = fixes.maxOf { it.speedKmh }
            rebaseTo = last
            publishTrail()
            publish(null, RecStatus.RECORDING)
        } else {
            finishSegment(last.tMs)
        }
    }

    fun reloadConfig() {
        val wasRecording = isRecording
        detector = TripDetector(prefs.detectorConfig())
        if (wasRecording) detector.resumeRecording()
    }

    suspend fun onGps(raw: GpsFix) {
        lastRaw = raw
        val accuracy = raw.accuracyM
        if (accuracy != null && accuracy > MAX_ACCURACY_M) {
            publish(raw, if (isRecording) RecStatus.RECORDING else RecStatus.WAITING)
            return
        }
        lastFixMs = raw.tMs

        // A stationary receiver wanders; keep the last position while the car is not moving.
        val fix = if (raw.speedKmh < STILL_KMH && !holdLat.isNaN()) {
            raw.copy(lat = holdLat, lon = holdLon)
        } else {
            holdLat = raw.lat
            holdLon = raw.lon
            raw
        }

        if (!isRecording) {
            prebuffer.addLast(fix)
            while (prebuffer.size > 12 || (prebuffer.isNotEmpty() && fix.tMs - prebuffer.first().tMs > 15_000)) {
                prebuffer.removeFirst()
            }
        }

        var startedNow = false
        when (val ev = detector.onFix(fix.tMs, fix.speedKmh)) {
            is TripEvent.Start -> {
                startSegment(ev.fromMs, fix.tMs)
                startedNow = true
            }
            is TripEvent.End -> {
                finishSegment(ev.atMs)
                publish(fix, RecStatus.WAITING)
                return
            }
            TripEvent.None -> Unit
        }
        if (isRecording) {
            // The fix that started the trip was already added together with the ones before it.
            if (!startedNow) append(fix)
            if (fix.tMs - lastFlushMs >= FLUSH_MS) flush(fix.tMs)
        }
        publish(fix, if (isRecording) RecStatus.RECORDING else RecStatus.WAITING)
    }

    /** Called about every 30 seconds so a trip also ends when the fixes stop coming. */
    suspend fun tick(nowMs: Long) {
        val ev = detector.endIfSilent(nowMs, lastFixMs)
        if (ev is TripEvent.End) {
            finishSegment(ev.atMs)
            publish(null, RecStatus.WAITING)
        } else if (isRecording && nowMs - lastFlushMs >= FLUSH_MS) {
            flush(nowMs)
        }
    }

    /** The person pressed "start now". */
    suspend fun manualStart() {
        val raw = lastRaw ?: return
        if (isRecording) return
        detector.resumeRecording()
        prebuffer.clear()
        prebuffer.addLast(raw)
        startSegment(raw.tMs, raw.tMs)
        publish(raw, RecStatus.RECORDING)
    }

    /** The person pressed "finish". */
    suspend fun manualStop() {
        if (!isRecording) return
        finishSegment(lastFixMs)
        publish(lastRaw, RecStatus.WAITING)
    }

    /** The service is going away: save what is in memory but leave the trip open so it can resume. */
    suspend fun shutdown(nowMs: Long) {
        if (isRecording) flush(nowMs)
    }

    // ---------------------------------------------------------------------------------------

    private suspend fun startSegment(fromMs: Long, nowMs: Long) {
        val start = prebuffer.firstOrNull { it.tMs >= fromMs } ?: prebuffer.lastOrNull() ?: return
        val journeyId = dao.insertJourney(JourneyEntity(createdMs = nowMs))
        val seed = emptySegment(journeyId, start)
        val id = dao.insertSegment(seed)
        segment = seed.copy(id = id)

        current.clear()
        unsaved.clear()
        acc.reset()
        lastStoredMs = -1
        maxSpeed = 0.0
        movingMs = 0
        lastMovingCheckMs = -1
        baseElectric = null
        baseFuel = null
        baseRegen = null
        rebaseTo = null
        lastFlushMs = nowMs

        val seedFixes = prebuffer.filter { it.tMs >= start.tMs }
        prebuffer.clear()
        for (f in seedFixes) append(f)
    }

    private fun emptySegment(journeyId: Long, at: GpsFix) = SegmentEntity(
        journeyId = journeyId, startMs = at.tMs, endMs = at.tMs, open = true,
        distanceM = 0.0, durationMs = 0, movingMs = 0, maxSpeedKmh = 0.0, ascentM = 0.0, descentM = 0.0,
        startLat = at.lat, startLon = at.lon, endLat = at.lat, endLon = at.lon,
        electricWh = null, fuelMl = null, regenWh = null, maxPowerKw = null,
        batteryFromPct = null, batteryToPct = null, source = vehicle.name,
    )

    private fun append(g: GpsFix) {
        val dist = acc.add(g.tMs, g.lat, g.lon, g.speedKmh)
        if (g.speedKmh > maxSpeed) maxSpeed = g.speedKmh
        if (lastMovingCheckMs >= 0 && g.speedKmh >= Timeline.MOVING_KMH) {
            movingMs += (g.tMs - lastMovingCheckMs).coerceIn(0, 5_000)
        }
        lastMovingCheckMs = g.tMs

        if (!SamplingPolicy.shouldStore(lastStoredMs, g.tMs, g.speedKmh)) return
        val r = vehicle.read()
        var elec: Double? = null
        var fuel: Double? = null
        var regen: Double? = null
        if (r != null) {
            val keep = rebaseTo
            // Local copies: a property of a class from another module cannot be smart-cast.
            val eCounter = r.electricWhCounter
            val fCounter = r.fuelMlCounter
            val rCounter = r.regenWhCounter
            if (eCounter != null) {
                val base = baseElectric ?: (eCounter - (keep?.electricWh ?: 0.0)).also { baseElectric = it }
                elec = eCounter - base
            }
            if (fCounter != null) {
                val base = baseFuel ?: (fCounter - (keep?.fuelMl ?: 0.0)).also { baseFuel = it }
                fuel = fCounter - base
            }
            if (rCounter != null) {
                val base = baseRegen ?: (rCounter - (keep?.regenWh ?: 0.0)).also { baseRegen = it }
                regen = rCounter - base
            }
            rebaseTo = null
        }
        val fix = Fix(
            tMs = g.tMs, lat = g.lat, lon = g.lon, altM = g.altM, speedKmh = g.speedKmh,
            headingDeg = g.headingDeg, accuracyM = g.accuracyM, distM = dist,
            batteryPct = r?.batteryPct, electricWh = elec, fuelMl = fuel, regenWh = regen, powerKw = r?.powerKw,
        )
        current.add(fix)
        unsaved.add(fix)
        lastStoredMs = g.tMs
    }

    private suspend fun flush(nowMs: Long) {
        val seg = segment ?: return
        if (unsaved.isNotEmpty()) {
            dao.insertSamples(unsaved.map { SampleEntity.from(seg.id, it) })
            unsaved.clear()
        }
        if (current.isNotEmpty()) {
            val s = Timeline(listOf(current)).total()
            val updated = seg.copy(
                endMs = current.last().tMs,
                distanceM = s.distanceM, durationMs = s.durationMs, movingMs = s.movingMs,
                maxSpeedKmh = s.maxSpeedKmh, ascentM = s.ascentM, descentM = s.descentM,
                endLat = current.last().lat, endLon = current.last().lon,
                electricWh = s.electricWh, fuelMl = s.fuelMl, regenWh = s.regenWh, maxPowerKw = s.maxPowerKw,
                batteryFromPct = s.batteryFromPct, batteryToPct = s.batteryToPct,
            )
            dao.updateSegment(updated)
            segment = updated
        }
        lastFlushMs = nowMs
        publishTrail()
    }

    private suspend fun finishSegment(atMs: Long) {
        val seg = segment
        if (seg == null) {
            detector.reset()
            return
        }
        flush(atMs)
        val trimmed = SamplingPolicy.trimTrailingStill(current)
        val distance = trimmed.lastOrNull()?.distM ?: 0.0
        if (trimmed.isEmpty() || distance < MIN_TRIP_M) {
            dao.deleteJourney(seg.journeyId)
        } else {
            dao.deleteSamplesAfter(seg.id, trimmed.last().tMs)
            val s = Timeline(listOf(trimmed)).total()
            dao.updateSegment(
                (segment ?: seg).copy(
                    open = false, endMs = trimmed.last().tMs,
                    distanceM = s.distanceM, durationMs = s.durationMs, movingMs = s.movingMs,
                    maxSpeedKmh = s.maxSpeedKmh, ascentM = s.ascentM, descentM = s.descentM,
                    endLat = trimmed.last().lat, endLon = trimmed.last().lon,
                    electricWh = s.electricWh, fuelMl = s.fuelMl, regenWh = s.regenWh, maxPowerKw = s.maxPowerKw,
                    batteryFromPct = s.batteryFromPct, batteryToPct = s.batteryToPct,
                ),
            )
        }
        segment = null
        current.clear()
        unsaved.clear()
        prebuffer.clear()
        detector.reset()
        RecorderState.setTrail(DoubleArray(0), DoubleArray(0))
    }

    private fun publishTrail() {
        val n = current.size
        val lat = DoubleArray(n) { current[it].lat }
        val lon = DoubleArray(n) { current[it].lon }
        RecorderState.setTrail(lat, lon)
    }

    private fun publish(g: GpsFix?, status: RecStatus) {
        RecorderState.update { old ->
            val recording = status == RecStatus.RECORDING
            old.copy(
                status = status,
                gpsAccuracyM = g?.accuracyM?.toFloat() ?: old.gpsAccuracyM,
                lastFixMs = g?.tMs ?: old.lastFixMs,
                lat = g?.lat ?: old.lat,
                lon = g?.lon ?: old.lon,
                speedKmh = g?.speedKmh ?: old.speedKmh,
                altM = g?.altM ?: old.altM,
                headingDeg = g?.headingDeg ?: old.headingDeg,
                distanceM = if (recording) acc.totalM else 0.0,
                tripStartMs = if (recording) (segment?.startMs ?: old.tripStartMs) else 0,
                tripMovingMs = if (recording) movingMs else 0,
                maxSpeedKmh = if (recording) maxSpeed else 0.0,
                source = vehicle.name,
                vehicleData = vehicle.providesVehicleData,
            )
        }
    }

    companion object {
        private const val MAX_ACCURACY_M = 50.0
        private const val STILL_KMH = 1.0
        private const val MIN_TRIP_M = 50.0
        private const val FLUSH_MS = 10_000L
    }
}
