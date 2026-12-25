// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import java.util.Locale
import kotlin.math.roundToInt

/** Something to say, in pieces that make sense one after the other, so that the first can be heard while the next is prepared. */
data class Spoken(val parts: List<String>) {
    val text: String get() = parts.joinToString(" ")
}

/** Turns instructions into sentences, for the voice and the screen. The words do not depend on the route service. */
class Phrases(private val turkish: Boolean) {

    fun action(s: RouteStep): String = if (turkish) tr(s) else en(s)

    private fun tr(s: RouteStep): String = when (s.maneuver) {
        Maneuver.DEPART -> "yola çıkın"
        Maneuver.STRAIGHT -> "düz devam edin"
        Maneuver.KEEP_LEFT -> "soldan devam edin"
        Maneuver.KEEP_RIGHT -> "sağdan devam edin"
        Maneuver.SLIGHT_LEFT -> "hafif sola dönün"
        Maneuver.LEFT -> "sola dönün"
        Maneuver.SHARP_LEFT -> "keskin sola dönün"
        Maneuver.SLIGHT_RIGHT -> "hafif sağa dönün"
        Maneuver.RIGHT -> "sağa dönün"
        Maneuver.SHARP_RIGHT -> "keskin sağa dönün"
        Maneuver.U_TURN -> "U dönüşü yapın"
        Maneuver.ROUNDABOUT -> TR_ORDER.getOrNull(s.exit - 1)?.let { "dönel kavşakta $it çıkıştan çıkın" } ?: "dönel kavşağa girin"
        Maneuver.EXIT_LEFT -> "soldaki çıkıştan çıkın"
        Maneuver.EXIT_RIGHT -> "sağdaki çıkıştan çıkın"
        Maneuver.MERGE -> "yola katılın"
        Maneuver.FERRY -> "feribota binin"
        Maneuver.WAYPOINT -> "durağa varacaksınız"
        Maneuver.ARRIVE -> "hedefinize varacaksınız"
    }

    private fun en(s: RouteStep): String = when (s.maneuver) {
        Maneuver.DEPART -> "start driving"
        Maneuver.STRAIGHT -> "go straight on"
        Maneuver.KEEP_LEFT -> "keep left"
        Maneuver.KEEP_RIGHT -> "keep right"
        Maneuver.SLIGHT_LEFT -> "turn slightly left"
        Maneuver.LEFT -> "turn left"
        Maneuver.SHARP_LEFT -> "turn sharp left"
        Maneuver.SLIGHT_RIGHT -> "turn slightly right"
        Maneuver.RIGHT -> "turn right"
        Maneuver.SHARP_RIGHT -> "turn sharp right"
        Maneuver.U_TURN -> "make a U-turn"
        Maneuver.ROUNDABOUT -> EN_ORDER.getOrNull(s.exit - 1)?.let { "at the roundabout take the $it exit" } ?: "enter the roundabout"
        Maneuver.EXIT_LEFT -> "take the exit on the left"
        Maneuver.EXIT_RIGHT -> "take the exit on the right"
        Maneuver.MERGE -> "merge onto the road"
        Maneuver.FERRY -> "take the ferry"
        Maneuver.WAYPOINT -> "you will reach the stop"
        Maneuver.ARRIVE -> "you will reach your destination"
    }

    val arrived: String get() = if (turkish) "Hedefinize vardınız." else "You have arrived."
    /** [number] counts from 1. */
    fun stopReached(number: Int): String = if (turkish) {
        TR_STOPS.getOrNull(number - 1)?.let { "$it durağa vardınız." } ?: "Durağa vardınız."
    } else {
        "You have reached stop $number."
    }

    val rerouting: String get() = if (turkish) "Rota yeniden hesaplanıyor." else "Finding a new route."

    /** "300 metre sonra sağa dönün, Atatürk Caddesi. Ardından sola dönün." [distanceM] null: do it now. */
    fun sentence(step: RouteStep, distanceM: Double?, then: RouteStep?): Spoken {
        val parts = ArrayList<String>()
        val road = if (step.maneuver == Maneuver.ARRIVE || step.maneuver == Maneuver.WAYPOINT) "" else spokenRoad(step.road)
        val sb = StringBuilder()
        if (distanceM != null) {
            val d = spokenDistance(distanceM)
            sb.append(if (turkish) "$d sonra " else "In $d, ")
        }
        sb.append(action(step)).append(if (road.isEmpty()) '.' else ',')
        parts.add(sb.substring(0, 1).uppercase(if (turkish) TR else Locale.ENGLISH) + sb.substring(1))
        if (road.isNotEmpty()) parts.add("$road.")
        if (then != null && then.maneuver != Maneuver.ARRIVE && then.maneuver != Maneuver.WAYPOINT) {
            parts.add((if (turkish) "Ardından " else "Then ") + action(then) + ".")
        }
        return Spoken(parts)
    }

    /** Short forms on maps are written, not spoken. */
    private fun spokenRoad(road: String): String {
        if (!turkish) return road.trim()
        return road.trim().split(" ").joinToString(" ") { SHORT[it.trimEnd('.').lowercase(TR)] ?: it }
    }

    fun spokenDistance(m: Double): String {
        if (m >= 950) {
            val tenths = if (m < 3000) (m / 500).roundToInt() * 5 else (m / 1000).roundToInt() * 10
            val number = if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}${if (turkish) "," else "."}${tenths % 10}"
            return when {
                turkish -> "$number kilometre"
                tenths == 10 -> "1 kilometre"
                else -> "$number kilometres"
            }
        }
        val step = if (m < 100) 10 else 50
        val r = maxOf(step, (m / step).roundToInt() * step)
        return if (turkish) "$r metre" else "$r metres"
    }

    private companion object {
        val TR: Locale = Locale("tr", "TR")
        val SHORT = mapOf(
            "cd" to "Caddesi", "cad" to "Caddesi", "sk" to "Sokak", "sok" to "Sokak",
            "blv" to "Bulvarı", "bulv" to "Bulvarı", "mah" to "Mahallesi", "mh" to "Mahallesi",
        )
        val TR_ORDER = listOf("birinci", "ikinci", "üçüncü", "dördüncü", "beşinci", "altıncı", "yedinci", "sekizinci")
        val TR_STOPS = listOf("Birinci", "İkinci", "Üçüncü", "Dördüncü", "Beşinci", "Altıncı", "Yedinci", "Sekizinci", "Dokuzuncu", "Onuncu")
        val EN_ORDER = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth")
    }
}

/**
 * Decides when to speak. Each instruction is announced up to three times: well ahead, shortly
 * before, and right at the point. How far ahead depends on the speed, so there is always time to act.
 */
class VoicePlan(private val phrases: Phrases) {

    private enum class Stage { NONE, FAR, NEAR, NOW }

    private var step: RouteStep? = null
    private var said = Stage.NONE

    /** What to say now, or null. Call it for every new [Progress]. */
    fun next(p: Progress, speedKmh: Double): Spoken? {
        val s = p.next ?: return null
        if (p.offRoute || p.arrived || !p.onLine) return null
        if (s != step) {
            step = s
            said = Stage.NONE
        }
        val stage = Stage.values().lastOrNull { it != Stage.NONE && p.nextInM <= startsAt(it, speedKmh) } ?: return null
        if (stage <= said) return null
        val before = said
        said = stage
        if (silent(s, stage, before)) return null
        return words(s, stage, p.nextInM, p.then)
    }

    /** What will most likely be said within the next seconds, so that it can be prepared. */
    fun upcoming(p: Progress, speedKmh: Double): Spoken? {
        val s = p.next ?: return null
        if (p.offRoute || p.arrived) return null
        val done = if (s == step) said else Stage.NONE
        val stage = Stage.values().firstOrNull { it > done } ?: return null
        val at = startsAt(stage, speedKmh)
        if (p.nextInM <= at || p.nextInM > at + speedKmh / 3.6 * PREPARE_S || silent(s, stage, done)) return null
        return words(s, stage, at, p.then)
    }

    private fun startsAt(stage: Stage, speedKmh: Double): Double {
        val v = speedKmh / 3.6
        return when (stage) {
            Stage.NONE -> Double.MAX_VALUE
            Stage.FAR -> (v * 40).coerceIn(400.0, 1_500.0)
            Stage.NEAR -> (v * 14).coerceIn(120.0, 500.0)
            Stage.NOW -> (v * 4).coerceIn(25.0, 100.0)
        }
    }

    private fun silent(s: RouteStep, stage: Stage, before: Stage): Boolean =
        // "You have arrived" is said on arrival; saying it twice within seconds is only noise.
        stage == Stage.NOW && (s.maneuver == Maneuver.ARRIVE || s.maneuver == Maneuver.WAYPOINT) ||
            // Straight on needs one hint, not three.
            s.maneuver == Maneuver.STRAIGHT && before != Stage.NONE

    private fun words(s: RouteStep, stage: Stage, inM: Double, then: RouteStep?): Spoken =
        phrases.sentence(s, if (stage == Stage.NOW) null else inM, if (stage == Stage.FAR) null else then)

    private companion object {
        const val PREPARE_S = 8.0
    }
}
