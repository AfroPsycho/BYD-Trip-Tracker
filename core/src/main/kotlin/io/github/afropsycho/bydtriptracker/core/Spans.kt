// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import java.util.Calendar
import java.util.TimeZone

/** Days, weeks from Monday, and months of the calendar. */
enum class Span { DAY, WEEK, MONTH;

    /** When the span that [ms] lies in began. */
    fun startOf(ms: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        when (this) {
            DAY -> Unit
            WEEK -> c.add(Calendar.DAY_OF_MONTH, -((c.get(Calendar.DAY_OF_WEEK) + 5) % 7))
            MONTH -> c.set(Calendar.DAY_OF_MONTH, 1)
        }
        return c.timeInMillis
    }

    /** The beginnings of the last [n] spans, the oldest first and the one of [nowMs] last. */
    fun last(n: Int, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Long> {
        val out = ArrayList<Long>()
        var s = startOf(nowMs, zone)
        repeat(n) {
            out.add(s)
            s = startOf(s - 1, zone)
        }
        return out.reversed()
    }
}

object Thrift {
    /** What is in a litre of petrol, to compare electric and petrol kilometres. */
    private const val KWH_PER_LITRE = 8.9
    private const val LEAST_M = 10_000.0

    /** Electricity and fuel together, in kWh per 100 km. Null for short drives, where one traffic light decides, and without car data. */
    fun kwhPer100(s: Stats): Double? {
        val wh = s.electricWh ?: return null
        val ml = s.fuelMl ?: return null
        if (s.distanceM < LEAST_M) return null
        return ((wh / 1000 + ml / 1000 * KWH_PER_LITRE) / (s.distanceM / 100_000)).takeIf { it > 0 }
    }
}
