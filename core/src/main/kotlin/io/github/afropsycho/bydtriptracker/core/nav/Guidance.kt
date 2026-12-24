// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import java.util.Locale
import kotlin.math.roundToInt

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
        Maneuver.ARRIVE -> "you will reach your destination"
    }

    val arrived: String get() = if (turkish) "Hedefinize vardınız." else "You have arrived."
    val rerouting: String get() = if (turkish) "Rota yeniden hesaplanıyor." else "Finding a new route."

    /** "300 metre sonra sağa dönün, Atatürk Caddesi. Ardından sola dönün." [distanceM] null: do it now. */
    fun sentence(step: RouteStep, distanceM: Double?, then: RouteStep?): String {
        val sb = StringBuilder()
        if (distanceM != null) {
            val d = spokenDistance(distanceM)
            sb.append(if (turkish) "$d sonra " else "In $d, ")
        }
        sb.append(action(step))
        if (step.road.isNotBlank() && step.maneuver != Maneuver.ARRIVE) sb.append(", ").append(step.road)
        sb.append('.')
        if (then != null && then.maneuver != Maneuver.ARRIVE) {
            sb.append(if (turkish) " Ardından " else " Then ").append(action(then)).append('.')
        }
        val first = sb.substring(0, 1).uppercase(if (turkish) TR else Locale.ENGLISH)
        return first + sb.substring(1)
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
        val TR_ORDER = listOf("birinci", "ikinci", "üçüncü", "dördüncü", "beşinci", "altıncı", "yedinci", "sekizinci")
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
    fun next(p: Progress, speedKmh: Double): String? {
        val s = p.next ?: return null
        if (p.offRoute || p.arrived) return null
        if (s != step) {
            step = s
            said = Stage.NONE
        }
        val v = speedKmh / 3.6
        val now = (v * 4).coerceIn(25.0, 100.0)
        val near = (v * 14).coerceIn(120.0, 500.0)
        val far = (v * 40).coerceIn(400.0, 1_500.0)
        val stage = when {
            p.nextInM <= now -> Stage.NOW
            p.nextInM <= near -> Stage.NEAR
            p.nextInM <= far -> Stage.FAR
            else -> return null
        }
        if (stage <= said) return null
        val before = said
        said = stage
        // "You have arrived" is said on arrival; saying it twice within seconds is only noise.
        if (stage == Stage.NOW && s.maneuver == Maneuver.ARRIVE) return null
        // Straight on needs one hint, not three.
        if (s.maneuver == Maneuver.STRAIGHT && before != Stage.NONE) return null
        return phrases.sentence(s, if (stage == Stage.NOW) null else p.nextInM, if (stage == Stage.FAR) null else p.then)
    }
}
