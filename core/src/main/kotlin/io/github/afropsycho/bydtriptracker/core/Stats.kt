// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/**
 * Numbers about a stretch of driving: a whole trip, a part before or after a moment, or a range.
 * Energy fields are null when the car did not provide them (GPS only mode).
 * [electricWh] is the net battery energy used, so it already includes what regeneration gave back.
 */
data class Stats(
    val distanceM: Double = 0.0,
    val durationMs: Long = 0,
    val movingMs: Long = 0,
    val maxSpeedKmh: Double = 0.0,
    val ascentM: Double = 0.0,
    val descentM: Double = 0.0,
    val electricWh: Double? = null,
    val fuelMl: Double? = null,
    val regenWh: Double? = null,
    val maxPowerKw: Double? = null,
    val batteryFromPct: Double? = null,
    val batteryToPct: Double? = null,
    /** Remaining range (battery and fuel together) at the first and last sample of the stretch. */
    val rangeFromKm: Double? = null,
    val rangeToKm: Double? = null,
    /** Fuel gauge at the start (once it has settled) and at the end of the stretch. */
    val fuelFromPct: Double? = null,
    val fuelToPct: Double? = null,
    /** Kilometres the car itself counted as electric and as hybrid. */
    val evKm: Double? = null,
    val hevKm: Double? = null,
) {
    /** Battery energy that went out, before what braking gave back. Null when the two cannot be told apart. */
    val spentWh: Double?
        get() {
            val net = electricWh ?: return null
            val gained = regenWh ?: return null
            return maxOf(0.0, net + gained)
        }

    val avgSpeedKmh: Double
        get() = if (durationMs > 0) distanceM / 1000.0 / (durationMs / 3_600_000.0) else 0.0

    /** kWh per 100 km, or null when there is no energy data or the distance is too short to mean anything. */
    val electricKwhPer100Km: Double?
        get() = electricWh?.takeIf { distanceM >= MIN_DISTANCE_FOR_RATE_M }
            ?.let { it / 1000.0 / (distanceM / 100_000.0) }

    /** Litres per 100 km, or null when there is no fuel data or the distance is too short. */
    val fuelLPer100Km: Double?
        get() = fuelMl?.takeIf { distanceM >= MIN_DISTANCE_FOR_RATE_M }
            ?.let { it / 1000.0 / (distanceM / 100_000.0) }

    /** Adds two stretches that follow each other (used to sum the segments of a journey). */
    operator fun plus(o: Stats): Stats = Stats(
        distanceM = distanceM + o.distanceM,
        durationMs = durationMs + o.durationMs,
        movingMs = movingMs + o.movingMs,
        maxSpeedKmh = maxOf(maxSpeedKmh, o.maxSpeedKmh),
        ascentM = ascentM + o.ascentM,
        descentM = descentM + o.descentM,
        electricWh = sumNullable(electricWh, o.electricWh),
        fuelMl = sumNullable(fuelMl, o.fuelMl),
        regenWh = sumNullable(regenWh, o.regenWh),
        maxPowerKw = maxNullable(maxPowerKw, o.maxPowerKw),
        batteryFromPct = batteryFromPct ?: o.batteryFromPct,
        batteryToPct = o.batteryToPct ?: batteryToPct,
        rangeFromKm = rangeFromKm ?: o.rangeFromKm,
        rangeToKm = o.rangeToKm ?: rangeToKm,
        fuelFromPct = fuelFromPct ?: o.fuelFromPct,
        fuelToPct = o.fuelToPct ?: fuelToPct,
        evKm = sumNullable(evKm, o.evKm),
        hevKm = sumNullable(hevKm, o.hevKm),
    )

    companion object {
        const val MIN_DISTANCE_FOR_RATE_M = 500.0

        private fun sumNullable(a: Double?, b: Double?): Double? =
            if (a == null && b == null) null else (a ?: 0.0) + (b ?: 0.0)

        private fun maxNullable(a: Double?, b: Double?): Double? =
            if (a == null) b else if (b == null) a else maxOf(a, b)
    }
}

/**
 * Electricity the way it is shown: what was used is negative, what was gained positive, and the net is
 * their sum. In tenths of a kWh, rounded so that the sum of the shown numbers is always right.
 */
class EnergyShown private constructor(val spent: Int?, val gained: Int?, val net: Int) {
    companion object {
        fun of(s: Stats): EnergyShown? {
            val net = tenths(-(s.electricWh ?: return null))
            val regen = s.regenWh ?: return EnergyShown(null, null, net)
            val gained = maxOf(tenths(regen), net)
            return EnergyShown(net - gained, gained, net)
        }

        private fun tenths(wh: Double): Int = Math.round(wh / 100.0).toInt()
    }
}

/** Cost of a stretch of driving, or of what was taken in during a break. Null without a price or without data. */
object Cost {
    fun of(refill: Refill, tank: Tank, electricPricePerKwh: Double, fuelPricePerLitre: Double): Double? =
        of(
            Stats(electricWh = refill.chargedWh(tank), fuelMl = refill.fuelMl(tank)),
            electricPricePerKwh, fuelPricePerLitre,
        )

    fun of(stats: Stats, electricPricePerKwh: Double, fuelPricePerLitre: Double): Double? {
        var total = 0.0
        var any = false
        val wh = stats.electricWh
        if (wh != null && electricPricePerKwh > 0) {
            total += wh / 1000.0 * electricPricePerKwh
            any = true
        }
        val ml = stats.fuelMl
        if (ml != null && fuelPricePerLitre > 0) {
            total += ml / 1000.0 * fuelPricePerLitre
            any = true
        }
        return if (any) total else null
    }
}
