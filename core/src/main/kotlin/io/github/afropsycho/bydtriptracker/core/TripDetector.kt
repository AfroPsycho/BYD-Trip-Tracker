// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

data class DetectorConfig(
    /** A trip starts when the speed stays at or above this... */
    val startKmh: Double = 5.0,
    /** ...for this long. */
    val startHoldMs: Long = 3_000,
    /** Below this speed the car counts as standing still. */
    val stillKmh: Double = 1.0,
    /**
     * Without a gear signal, a trip ends after the car has stood still this long. It has to be much
     * longer than any red light.
     */
    val endStillMs: Long = 10 * 60_000L,
    /** The same while the gearbox says the car is not parked: only a safety net for a stuck signal. */
    val endStillInGearMs: Long = 60 * 60_000L,
    /** Moving this long in a gear that should not start a trip (rolling in N) starts it anyway. */
    val startHoldOddGearMs: Long = 20_000,
)

sealed interface TripEvent {
    data object None : TripEvent

    /** Recording should start; samples from [fromMs] on belong to the trip. */
    data class Start(val fromMs: Long) : TripEvent

    /**
     * The trip is over. [atMs] is the moment the car last stopped moving, or the moment it was put
     * in P when [parked] is true.
     */
    data class End(val atMs: Long, val parked: Boolean = false) : TripEvent
}

/**
 * Decides when a trip starts and ends. With a gear signal a trip runs from D to P. Without one it
 * goes by speed alone: moving starts a trip, a long standstill ends it.
 */
class TripDetector(private val cfg: DetectorConfig = DetectorConfig()) {

    enum class State { IDLE, RECORDING }

    var state: State = State.IDLE
        private set

    private var candidateMs = -1L
    private var stillSinceMs = -1L

    /** When the car left P, or -1. What it did between P and D (reversing out) belongs to the trip. */
    private var leftParkMs = -1L

    /** False after a manual stop, until the car stands (or leaves D): otherwise it would start again at once. */
    private var armed = true

    /** True once the trip has seen a gear other than P, so a trip started by hand in P is not ended by that P. */
    private var leftParkInTrip = false

    private var movingInParkSinceMs = -1L

    /** The car drove while the signal said P: the signal is wrong on this car and is ignored from then on. */
    var gearBroken = false
        private set

    fun onFix(tMs: Long, speedKmh: Double, gearSignal: Gear? = null): TripEvent {
        checkSignal(tMs, speedKmh, gearSignal)
        val gear = if (gearBroken) null else gearSignal
        if (gear == Gear.P) leftParkMs = -1 else if (gear != null && leftParkMs < 0) leftParkMs = tMs
        return if (state == State.IDLE) whileIdle(tMs, speedKmh, gear) else whileRecording(tMs, speedKmh, gear)
    }

    private fun checkSignal(tMs: Long, speedKmh: Double, gear: Gear?) {
        if (gear == Gear.P && speedKmh >= DRIVING_KMH) {
            if (movingInParkSinceMs < 0) movingInParkSinceMs = tMs
            if (tMs - movingInParkSinceMs >= BROKEN_AFTER_MS) gearBroken = true
        } else {
            movingInParkSinceMs = -1
        }
    }

    private fun whileIdle(tMs: Long, speedKmh: Double, gear: Gear?): TripEvent {
        if (!armed) {
            armed = if (gear != null) !gear.isForward else speedKmh < cfg.stillKmh
            if (!armed) return TripEvent.None
        }
        if (gear != null && gear.isForward) return begin(if (leftParkMs >= 0) leftParkMs else tMs)
        if (speedKmh >= cfg.startKmh) {
            if (candidateMs < 0) candidateMs = tMs
            val hold = if (gear == null) cfg.startHoldMs else cfg.startHoldOddGearMs
            if (tMs - candidateMs >= hold) return begin(candidateMs)
        } else {
            candidateMs = -1
        }
        return TripEvent.None
    }

    private fun begin(fromMs: Long): TripEvent {
        state = State.RECORDING
        candidateMs = -1
        stillSinceMs = -1
        leftParkInTrip = true
        return TripEvent.Start(fromMs)
    }

    private fun whileRecording(tMs: Long, speedKmh: Double, gear: Gear?): TripEvent {
        if (gear == Gear.P) {
            if (leftParkInTrip && speedKmh < cfg.startKmh) {
                reset()
                return TripEvent.End(tMs, parked = true)
            }
        } else if (gear != null) {
            leftParkInTrip = true
        }
        if (speedKmh < cfg.stillKmh) {
            if (stillSinceMs < 0) stillSinceMs = tMs
            val limit = if (gear == null) cfg.endStillMs else maxOf(cfg.endStillMs, cfg.endStillInGearMs)
            if (tMs - stillSinceMs >= limit) {
                val at = stillSinceMs
                reset()
                // Still in D: wait until the lever moves before another trip can start.
                armed = gear == null || !gear.isForward
                return TripEvent.End(at)
            }
        } else {
            stillSinceMs = -1
        }
        return TripEvent.None
    }

    /** No fix has arrived for [silentMs]: end the trip at the last known time. */
    fun endIfSilent(nowMs: Long, lastFixMs: Long, silentMs: Long = cfg.endStillMs): TripEvent {
        if (state == State.RECORDING && nowMs - lastFixMs >= silentMs) {
            reset()
            return TripEvent.End(lastFixMs)
        }
        return TripEvent.None
    }

    /** Continue a trip that was already open (after the app restarted). It ends at the next P. */
    fun resumeRecording() {
        state = State.RECORDING
        candidateMs = -1
        stillSinceMs = -1
        leftParkInTrip = true
    }

    /** The person started a trip by hand, possibly while the car is still in P. */
    fun manualStart() {
        resumeRecording()
        leftParkInTrip = false
    }

    /** The person ended the trip by hand. */
    fun manualStop() {
        reset()
        armed = false
    }

    fun reset() {
        state = State.IDLE
        candidateMs = -1
        stillSinceMs = -1
        leftParkInTrip = false
        armed = true
    }

    private companion object {
        const val DRIVING_KMH = 10.0
        const val BROKEN_AFTER_MS = 5_000L
    }
}

/** How often a sample is kept: every second while driving, every ten seconds while standing still. */
object SamplingPolicy {
    fun shouldStore(lastStoredMs: Long, tMs: Long, speedKmh: Double): Boolean {
        if (lastStoredMs < 0) return true
        val needed = if (speedKmh >= Timeline.MOVING_KMH) 900L else 9_000L
        return tMs - lastStoredMs >= needed
    }

    /**
     * Removes the long standing-still tail a trip collects before the detector decides it is over.
     * Keeps [keepMs] of it so the end point is still there. Returns an empty list when the car never moved.
     */
    fun trimTrailingStill(fixes: List<Fix>, stillKmh: Double = 1.0, keepMs: Long = 10_000L): List<Fix> {
        val lastMoving = fixes.indexOfLast { it.speedKmh >= stillKmh }
        if (lastMoving < 0) return emptyList()
        val cutoff = fixes[lastMoving].tMs + keepMs
        return fixes.filterIndexed { idx, f -> idx <= lastMoving || f.tMs <= cutoff }
    }
}
