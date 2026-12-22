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
    /** A trip ends after the car has stood still this long. */
    val endStillMs: Long = 10 * 60_000L,
)

sealed interface TripEvent {
    data object None : TripEvent

    /** Recording should start; samples from [fromMs] on belong to the trip. */
    data class Start(val fromMs: Long) : TripEvent

    /** The trip is over; [atMs] is the moment the car last stopped moving. */
    data class End(val atMs: Long) : TripEvent
}

/** Decides from a stream of speeds when a trip starts and ends. Works on GPS speed only. */
class TripDetector(private val cfg: DetectorConfig = DetectorConfig()) {

    enum class State { IDLE, RECORDING }

    var state: State = State.IDLE
        private set

    private var candidateMs = -1L
    private var stillSinceMs = -1L

    fun onFix(tMs: Long, speedKmh: Double): TripEvent {
        when (state) {
            State.IDLE -> {
                if (speedKmh >= cfg.startKmh) {
                    if (candidateMs < 0) candidateMs = tMs
                    if (tMs - candidateMs >= cfg.startHoldMs) {
                        val from = candidateMs
                        candidateMs = -1
                        stillSinceMs = -1
                        state = State.RECORDING
                        return TripEvent.Start(from)
                    }
                } else {
                    candidateMs = -1
                }
            }
            State.RECORDING -> {
                if (speedKmh < cfg.stillKmh) {
                    if (stillSinceMs < 0) stillSinceMs = tMs
                    if (tMs - stillSinceMs >= cfg.endStillMs) {
                        val at = stillSinceMs
                        reset()
                        return TripEvent.End(at)
                    }
                } else {
                    stillSinceMs = -1
                }
            }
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

    /** Continue a trip that was already open (after the app restarted). */
    fun resumeRecording() {
        state = State.RECORDING
        candidateMs = -1
        stillSinceMs = -1
    }

    fun reset() {
        state = State.IDLE
        candidateMs = -1
        stillSinceMs = -1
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
