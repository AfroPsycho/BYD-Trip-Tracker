// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

/** What the cameras should be doing. */
enum class Duty {
    NONE, DRIVE, SENTRY;
}

/** What the car says at one moment. Null where it says nothing. [parked], [neutral]: the gear; both false is D or R. */
data class CarMoment(
    val upMs: Long, val gearKnown: Boolean, val parked: Boolean, val neutral: Boolean,
    val speedKmh: Double?, val on: Boolean?, val off: Boolean?, val volts: Double?, val batteryPct: Double?,
)

/**
 * Decides between dashcam and sentry. The dashcam runs from D or R until P, N changes nothing. Sentry runs in P
 * with the car on, and on after switching off; half a minute after that the battery guard begins to watch.
 * Knows neither cameras nor files, so that it can be tried without a car.
 */
class DutyRule(private val mostHours: () -> Int, private val log: (String) -> Unit = {}) {
    private var driving = false
    private var lastDriveUp = -1L
    private var lastOnUp = -1L
    private var guard: PowerGuard? = null
    private var over = false

    /** Since when the car is off, or -1. */
    var offSinceUp = -1L
        private set

    /** Somebody is probably in the car or just getting out. */
    @Volatile
    var manned = false
        private set

    /** Why sentry ended or did not begin, as a name of [PowerGuard.Stop]. */
    var stopped = ""
        private set
    var sentryUntilUp = 0L
        private set

    /** [before] is what is being done now. [ended] is called once when sentry ends or may not begin. */
    fun next(m: CarMoment, dashcam: Boolean, sentry: Boolean, before: Duty, ended: (PowerGuard.Stop) -> Unit): Duty {
        val up = m.upMs
        val moves = (m.speedKmh ?: 0.0) > 1
        if (!m.gearKnown && moves) driving = true else if (m.gearKnown && !m.neutral) driving = !m.parked
        if (driving && (m.gearKnown || moves)) lastDriveUp = up
        // Without a gear only standing still for long tells that the drive is over.
        if (driving && up - lastDriveUp > AFTER_STILL_MS) driving = false
        if (m.on == true) lastOnUp = up
        offSinceUp = if (m.off != true) -1 else if (offSinceUp < 0) up else offSinceUp
        if (m.on == true) {
            over = false
            stopped = ""
        }
        val parkedOff = offSinceUp >= 0 && up - offSinceUp >= OFF_MS
        manned = !parkedOff

        fun end(why: PowerGuard.Stop) {
            over = true
            stopped = why.name
            guard = null
            sentryUntilUp = 0
            ended(why)
        }
        if (sentry && parkedOff && !over) {
            val most = mostHours() * 3_600_000L
            val g = guard ?: if (PowerGuard.mayStart(m.volts, m.batteryPct)) {
                log("sentry on, ${m.volts} V")
                PowerGuard(up, most).also {
                    guard = it
                    sentryUntilUp = up + most
                }
            } else if (m.volts == null && up - offSinceUp < OFF_MS * 3) {
                // The voltage can take a moment.
                return if (before == Duty.SENTRY) Duty.SENTRY else Duty.NONE
            } else {
                end(
                    when {
                        m.volts == null -> PowerGuard.Stop.UNREADABLE
                        m.volts < PowerGuard.LEAST_VOLTS -> PowerGuard.Stop.LOW_12V
                        else -> PowerGuard.Stop.LOW_BATTERY
                    },
                )
                return Duty.NONE
            }
            val stop = g.check(up, m.volts, m.batteryPct)
            if (stop == PowerGuard.Stop.NONE) return Duty.SENTRY
            end(stop)
        } else if (!parkedOff || !sentry) {
            guard = null
            sentryUntilUp = 0
        }
        // Switched off in P: the file is closed before the head unit goes to sleep.
        val done = m.on == false && (!m.gearKnown || m.parked)
        if (dashcam && !parkedOff && !done && driving) return Duty.DRIVE
        // In P with the car on, and on through the half minute after switching it off.
        if (sentry && !driving && !parkedOff) {
            if (m.on == true && m.gearKnown && m.parked) return Duty.SENTRY
            if (before == Duty.SENTRY && (offSinceUp >= 0 || !m.gearKnown && up - lastOnUp < ON_LOST_MS)) return Duty.SENTRY
        }
        return Duty.NONE
    }

    companion object {
        const val OFF_MS = 30_000L
        const val ON_LOST_MS = 30_000L
        const val AFTER_STILL_MS = 300_000L
    }
}
