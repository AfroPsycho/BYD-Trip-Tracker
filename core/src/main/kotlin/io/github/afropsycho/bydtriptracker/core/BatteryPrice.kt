// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** One charge: from and to are battery per cent, [price] is per kWh where it was charged; 0 when not known. */
data class Charge(val atMs: Long, val fromPct: Double, val toPct: Double, val price: Double)

/**
 * What a kWh in the battery cost. Electricity from home and from a station mixes in the battery, so a drive
 * costs the average of what is in it. Before the first charge known, [first] holds.
 */
class BatteryPrice(charges: List<Charge>, private val first: Double) {
    private val after: List<Pair<Long, Double>>

    init {
        var now = first
        after = charges.sortedBy { it.atMs }.map { c ->
            if (c.price > 0 && c.toPct > 0) {
                val left = c.fromPct.coerceIn(0.0, c.toPct)
                // What was in it at an unknown price takes the known one.
                now = if (now <= 0) c.price else (left * now + (c.toPct - left) * c.price) / c.toPct
            }
            c.atMs to now
        }
    }

    fun at(ms: Long): Double = after.lastOrNull { it.first <= ms }?.second ?: first
}
