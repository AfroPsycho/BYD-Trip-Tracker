// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** What the battery lost while the car stood, between the end of one drive and the start of the next. */
data class Parking(val startMs: Long, val endMs: Long, val fromPct: Double, val toPct: Double, /** Null for drives of older versions. */ val sentry: Boolean?) {
    val hours: Double get() = (endMs - startMs) / 3_600_000.0
    val lostPct: Double get() = fromPct - toPct

    companion object {
        private const val LEAST_MS = 30 * 60_000L

        /** Null when it is too short to say anything, a value is missing, or the car was charged. */
        fun of(startMs: Long, endMs: Long, fromPct: Double?, toPct: Double?, sentry: Boolean?): Parking? {
            if (fromPct == null || toPct == null || endMs - startMs < LEAST_MS) return null
            // One per cent more is the gauge correcting itself. More than that came out of a plug.
            if (toPct > fromPct + 1) return null
            return Parking(startMs, endMs, fromPct, toPct.coerceAtMost(fromPct), sentry)
        }

        /** Per hour over all of [list]: long stops weigh more, because the gauge only shows whole per cent. Null without any. */
        fun lostPctPerHour(list: List<Parking>): Double? {
            val h = list.sumOf { it.hours }
            return if (h <= 0) null else list.sumOf { it.lostPct } / h
        }
    }
}
