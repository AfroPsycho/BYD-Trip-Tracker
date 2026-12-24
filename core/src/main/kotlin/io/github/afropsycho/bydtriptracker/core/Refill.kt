// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** How much the car's battery and fuel tank hold, to turn percentages into kWh and litres. */
data class Tank(val batteryKwh: Double, val fuelL: Double)

/**
 * What the battery and the tank took in while the car was standing. Worked out from the last value
 * before the stop and the first one after it, so it does not matter that the head unit (and with it
 * this app) sleeps while the car charges.
 */
data class Refill(
    val batteryFromPct: Double?,
    val batteryToPct: Double?,
    val fuelFromPct: Double?,
    val fuelToPct: Double?,
) {
    val chargedPct: Double? get() = gain(batteryFromPct, batteryToPct, MIN_CHARGE_PCT)
    val fuelPct: Double? get() = gain(fuelFromPct, fuelToPct, MIN_FUEL_PCT)
    val isEmpty: Boolean get() = chargedPct == null && fuelPct == null

    /** Energy that arrived in the battery. The charger's meter shows a little more, because charging loses some. */
    fun chargedWh(tank: Tank): Double? = chargedPct?.let { it / 100.0 * tank.batteryKwh * 1000.0 }

    fun fuelMl(tank: Tank): Double? = fuelPct?.let { it / 100.0 * tank.fuelL * 1000.0 }

    private fun gain(from: Double?, to: Double?, min: Double): Double? =
        if (from == null || to == null) null else (to - from).takeIf { it >= min }

    companion object {
        /** Smaller rises are the gauge correcting itself, or fuel moving about in the tank. */
        const val MIN_CHARGE_PCT = 2.0
        const val MIN_FUEL_PCT = 4.0
    }
}
