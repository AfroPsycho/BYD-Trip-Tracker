// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import io.github.afropsycho.bydtriptracker.core.EnergyShown
import io.github.afropsycho.bydtriptracker.core.Stats
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Number and time formatting that reads the same in Turkish and English apart from the decimal mark. */
object Fmt {
    const val DASH = "–"

    private fun f(pattern: String, vararg a: Any?): String = String.format(Locale.getDefault(), pattern, *a)

    fun distance(m: Double): String = if (m < 1000) "${m.roundToInt()} m" else f("%.1f km", m / 1000.0)

    fun duration(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) f("%d:%02d:%02d", h, m, sec) else f("%d:%02d", m, sec)
    }

    fun speed(kmh: Double): String = f("%.0f km/h", kmh)

    fun meters(m: Double): String = f("%.0f m", m)

    fun kwh(wh: Double?): String = if (wh == null) DASH else f("%.2f kWh", wh / 1000.0)

    /** Used, gained and net electricity in one line: "−5,1 + 2,0 = −3,1 kWh". Only the net when the parts are unknown. */
    fun energy(s: Stats): String {
        val e = EnergyShown.of(s) ?: return DASH
        val gained = e.gained ?: return net(s)
        return "${signed(e.spent ?: 0)} + ${f("%.1f", gained / 10.0)} = ${signed(e.net)} kWh"
    }

    /** What the battery lost (−) or won (+) altogether. */
    fun net(s: Stats): String = EnergyShown.of(s)?.let { signed(it.net) + " kWh" } ?: DASH

    fun spent(s: Stats): String = EnergyShown.of(s)?.spent?.let { signed(it) + " kWh" } ?: DASH

    fun gained(s: Stats): String = EnergyShown.of(s)?.gained?.let { signed(it) + " kWh" } ?: DASH

    private fun signed(tenths: Int): String = (if (tenths < 0) "−" else if (tenths > 0) "+" else "") + f("%.1f", Math.abs(tenths) / 10.0)

    /** "64 → 45 %" */
    fun fromTo(a: Double?, b: Double?): String = if (a == null || b == null) DASH else f("%.0f → %.0f %%", a, b)

    fun litresShort(ml: Double): String = f("%.0f L", ml / 1000.0)

    fun litres(ml: Double?): String = if (ml == null) DASH else f("%.2f L", ml / 1000.0)

    fun kwhPer100(v: Double?): String = if (v == null) DASH else f("%.1f kWh/100 km", v)

    fun litresPer100(v: Double?): String = if (v == null) DASH else f("%.1f L/100 km", v)

    fun kw(v: Double?): String = if (v == null) DASH else f("%.0f kW", v)

    fun percent(v: Double?): String = if (v == null) DASH else f("%.0f %%", v)

    fun km(v: Double?): String = if (v == null) DASH else f("%.0f km", v)

    fun money(v: Double?): String = if (v == null) DASH else f("%.2f TL", v)

    fun timeOfDay(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date(ms))

    fun dateTime(ms: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(Date(ms))

    fun date(ms: Long): String = DateFormat.getDateInstance(DateFormat.LONG, Locale.getDefault()).format(Date(ms))

    /** Midnight of the local day of [ms], used to group the trip list by day. */
    fun dayStart(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun minutes(ms: Long): String {
        val min = (ms / 60_000.0).roundToInt()
        val turkish = Locale.getDefault().language == "tr"
        val h = if (turkish) "sa" else "h"
        val m = if (turkish) "dk" else "min"
        return if (min >= 60) "${min / 60} $h ${min % 60} $m" else "$min $m"
    }

    fun num(v: Double, digits: Int = 1): String = f("%.${digits}f", v)
}
