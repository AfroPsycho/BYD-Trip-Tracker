// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * What BYD's own navigation card on the instrument cluster shows. It takes ready-made texts and, as
 * [icon], the numbers of the AMap navigation broadcast.
 */
data class ClusterCard(
    val icon: Int,
    /** Of a roundabout, 0 when not known. */
    val exit: Int,
    val road: String,
    val distanceM: Int,
    val distance: String,
    val remainingM: Int,
    val remaining: String,
    val remainingS: Int,
    /** The time left with the time of arrival beside it. */
    val time: String,
    val arrival: String,
) {
    companion object {
        /** [p] is null while a route is being looked for. */
        fun of(p: Progress?, nowMs: Long, zone: TimeZone, turkish: Boolean): ClusterCard {
            val left = p?.remainingS?.coerceAtLeast(0.0) ?: 0.0
            val arrival = if (p == null) "" else SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(nowMs + (left * 1000).toLong()))
            val time = if (p == null) "" else "${duration(left, turkish)} - $arrival"
            val remaining = p?.remainingM?.coerceAtLeast(0.0) ?: 0.0
            val searching = p == null || p.offRoute
            // An arrow of the route the car has left would mislead.
            val next = if (searching) null else p!!.next
            val to = if (searching) 0.0 else if (next == null) remaining else p!!.nextInM.coerceAtLeast(0.0)
            return ClusterCard(
                icon = if (searching) NONE else icon(next?.maneuver),
                exit = if (next?.maneuver == Maneuver.ROUNDABOUT) next.exit else 0,
                road = if (searching) (if (turkish) "Yeni rota" else "New route") else next?.road.orEmpty(),
                // Below that the card says "now" in Chinese.
                distanceM = rounded(to).coerceAtLeast(10),
                distance = if (searching) "-" else distance(to, turkish),
                remainingM = remaining.roundToInt(),
                remaining = if (p == null) "-" else distance(remaining, turkish),
                remainingS = left.roundToInt(),
                time = time.ifEmpty { "-" },
                arrival = arrival.ifEmpty { "-" },
            )
        }

        private const val NONE = 0

        private fun icon(m: Maneuver?): Int = when (m) {
            Maneuver.LEFT -> 2
            Maneuver.RIGHT -> 3
            Maneuver.SLIGHT_LEFT, Maneuver.KEEP_LEFT, Maneuver.EXIT_LEFT -> 4
            Maneuver.SLIGHT_RIGHT, Maneuver.KEEP_RIGHT, Maneuver.EXIT_RIGHT -> 5
            Maneuver.SHARP_LEFT -> 6
            Maneuver.SHARP_RIGHT -> 7
            Maneuver.U_TURN -> 8
            Maneuver.ROUNDABOUT -> 11
            Maneuver.WAYPOINT, Maneuver.ARRIVE -> 15
            Maneuver.DEPART, Maneuver.STRAIGHT, Maneuver.MERGE, Maneuver.FERRY, null -> 9
        }

        /** In steps of ten metres, so that the card does not flicker. */
        private fun rounded(m: Double): Int = (m / 10).roundToInt() * 10

        private fun distance(m: Double, turkish: Boolean): String {
            val r = rounded(m)
            return when {
                r < 1_000 -> "$r m"
                m < 99_950 -> String.format(if (turkish) Locale.forLanguageTag("tr") else Locale.US, "%.1f km", m / 1000)
                else -> "${(m / 1000).roundToInt()} km"
            }
        }

        private fun duration(s: Double, turkish: Boolean): String {
            val min = ceil(s / 60).toInt()
            val m = if (turkish) "dk" else "min"
            return if (min < 60) "$min $m" else "${min / 60} ${if (turkish) "sa" else "h"} ${min % 60} $m"
        }
    }
}
