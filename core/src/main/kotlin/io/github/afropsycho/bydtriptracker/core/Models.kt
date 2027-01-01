// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/**
 * One recorded sample of a segment.
 *
 * [electricWh] is the net battery energy (used minus gained) and [regenWh] the energy gained.
 * [distM], [electricWh], [fuelMl] and [regenWh] are cumulative values that start at 0 at the first
 * sample of the segment. A value that is not available is null.
 */
data class Fix(
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    val altM: Double?,
    val speedKmh: Double,
    val headingDeg: Double?,
    val accuracyM: Double?,
    val distM: Double,
    val batteryPct: Double? = null,
    val electricWh: Double? = null,
    val fuelMl: Double? = null,
    val regenWh: Double? = null,
    val powerKw: Double? = null,
    /** Remaining range the car shows for its battery and for its fuel tank. */
    val evRangeKm: Double? = null,
    val fuelRangeKm: Double? = null,
    /** How full the fuel tank is. */
    val fuelPct: Double? = null,
    /** The same moment on the clock that runs since the head unit was started, and which start that was. Ties video to the route. */
    val upMs: Long? = null,
    val boot: Int? = null,
)

/** Raw reading from the car, with the car's own absolute counters. A value that is not available is null. */
data class VehicleReading(
    val speedKmh: Double? = null,
    val gear: Gear? = null,
    val batteryPct: Double? = null,
    val electricWhCounter: Double? = null,
    val fuelMlCounter: Double? = null,
    val powerKw: Double? = null,
    val evRangeKm: Double? = null,
    val fuelRangeKm: Double? = null,
    val fuelPct: Double? = null,
    /** Odometers of electric and hybrid driving, in whole kilometres. */
    val evKmCounter: Double? = null,
    val hevKmCounter: Double? = null,
    /** Whether the car is switched on. */
    val carOn: Boolean? = null,
) {
    /** Says nothing about driving. */
    val isEmpty: Boolean get() = copy(carOn = null) == NOTHING

    companion object {
        private val NOTHING = VehicleReading()
    }
}
