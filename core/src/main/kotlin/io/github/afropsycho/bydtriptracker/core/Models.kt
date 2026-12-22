// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/**
 * One recorded sample of a segment.
 *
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
)

/** Raw reading from the car, with the car's own absolute counters. Used from phase 2 on. */
data class VehicleReading(
    val batteryPct: Double?,
    val electricWhCounter: Double?,
    val fuelMlCounter: Double?,
    val regenWhCounter: Double?,
    val powerKw: Double?,
)
