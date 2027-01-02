// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

import kotlin.math.abs
import kotlin.math.sqrt

enum class Sensitivity { LOW, MEDIUM, HIGH }

/**
 * Looks for something that moves in front of a camera. The picture is small and grey and made of four
 * views side by side; each is compared with a slowly following background, so a change of light over
 * the whole view does not count, while a person walking through a part of it does.
 */
class MotionDetector(private val width: Int, private val height: Int) {
    private val background = FloatArray(width * height)
    private var seen = 0
    private val streak = IntArray(4)

    /** The view (0..3: top left, top right, bottom left, bottom right) in which something moves, or -1. */
    fun look(grey: ByteArray, s: Sensitivity): Int {
        val first = seen < WARM_UP
        seen++
        val w2 = width / 2
        val h2 = height / 2
        var hit = -1
        for (v in 0 until 4) {
            val x0 = if (v % 2 == 0) 0 else w2
            val y0 = if (v < 2) 0 else h2
            // The change of light of the whole view.
            var shift = 0f
            for (y in y0 until y0 + h2) for (x in x0 until x0 + w2) shift += (grey[y * width + x].toInt() and 0xFF) - background[y * width + x]
            shift /= w2 * h2
            var blocks = 0
            var by = y0
            while (by + BLOCK <= y0 + h2) {
                var bx = x0
                while (bx + BLOCK <= x0 + w2) {
                    var d = 0f
                    for (y in by until by + BLOCK) for (x in bx until bx + BLOCK) d += abs((grey[y * width + x].toInt() and 0xFF) - background[y * width + x] - shift)
                    if (d / (BLOCK * BLOCK) > DIFFERENCE[s.ordinal]) blocks++
                    bx += BLOCK
                }
                by += BLOCK
            }
            val all = (w2 / BLOCK) * (h2 / BLOCK)
            val share = blocks.toDouble() / all
            // More than most of the view at once is the light, or the camera itself.
            streak[v] = if (share >= SHARE[s.ordinal] && share < 0.7) streak[v] + 1 else 0
            if (!first && hit < 0 && streak[v] >= FRAMES) hit = v
        }
        val rate = if (first) 0.5f else 0.06f
        for (i in background.indices) background[i] += ((grey[i].toInt() and 0xFF) - background[i]) * (if (seen == 1) 1f else rate)
        return if (first) -1 else hit
    }

    fun reset() {
        seen = 0
        streak.fill(0)
    }

    private companion object {
        const val BLOCK = 5
        const val WARM_UP = 10

        /** So many pictures in a row: about half a second. */
        const val FRAMES = 3
        val DIFFERENCE = floatArrayOf(30f, 20f, 13f)
        val SHARE = doubleArrayOf(0.06, 0.03, 0.015)
    }
}

/** Finds a knock in the numbers of the acceleration sensor, in m/s². */
class ShockDetector {
    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0
    private var seen = 0

    /** How strong the jolt is, without gravity and slow movements. */
    fun jolt(x: Float, y: Float, z: Float): Double {
        if (seen == 0) {
            gx = x.toDouble()
            gy = y.toDouble()
            gz = z.toDouble()
        }
        seen++
        val dx = x - gx
        val dy = y - gy
        val dz = z - gz
        gx += dx * 0.1
        gy += dy * 0.1
        gz += dz * 0.1
        return if (seen < 20) 0.0 else sqrt(dx * dx + dy * dy + dz * dz)
    }

    companion object {
        /**
         * Standing still. Measured on a Seal U: closing a door 2.3 to 2.6, the boot 4.1, opening one 0.6, a hard
         * slap on a door 0.7 and on the bumper 0.35, pushing the car 0.3 to 0.55, a light knock on the glass or
         * people moving about less than 0.2. Wind and passing lorries were not measured.
         */
        fun parkedLimit(s: Sensitivity): Double = doubleArrayOf(1.5, 0.5, 0.28)[s.ordinal]

        /** While driving, where the road shakes the car all the time. */
        const val DRIVING_LIMIT = 9.0
    }
}

/** Finds hard braking in the speed of the car and, where the car tells it, the brake pedal. */
class BrakeDetector {
    private val times = LongArray(8)
    private val speeds = DoubleArray(8)
    private var n = 0
    private var quietUntil = 0L

    /** The braking in m/s² when it is hard, once per braking; otherwise null. Call a few times a second. */
    fun update(upMs: Long, speedKmh: Double, pedalPct: Double?): Double? {
        if (n == times.size) {
            System.arraycopy(times, 1, times, 0, n - 1)
            System.arraycopy(speeds, 1, speeds, 0, n - 1)
            n--
        }
        times[n] = upMs
        speeds[n] = speedKmh
        n++
        if (upMs < quietUntil || pedalPct != null && pedalPct < 20) return null
        for (i in 0 until n - 1) {
            val dt = (upMs - times[i]) / 1000.0
            if (dt < 0.9 || dt > 2.0) continue
            val a = (speeds[i] - speedKmh) / 3.6 / dt
            if (a >= HARD) {
                quietUntil = upMs + 8_000
                return a
            }
        }
        return null
    }

    companion object {
        /** About 20 km/h lost in one second. */
        const val HARD = 5.5
    }
}

/** Keeps the car's batteries safe while it is watched over. */
class PowerGuard(private val startUp: Long, private val mostMs: Long) {
    enum class Stop { NONE, LOW_12V, LOW_BATTERY, UNREADABLE, TIME }

    private var lowSince = -1L
    private var blindSince = -1L

    fun check(upMs: Long, volts: Double?, batteryPct: Double?): Stop {
        if (batteryPct != null && batteryPct <= LEAST_BATTERY) return Stop.LOW_BATTERY
        if (volts == null) {
            if (blindSince < 0) blindSince = upMs
            if (upMs - blindSince >= PATIENCE_MS) return Stop.UNREADABLE
        } else {
            blindSince = -1
            if (volts < LEAST_VOLTS) {
                if (lowSince < 0) lowSince = upMs
                if (upMs - lowSince >= PATIENCE_MS) return Stop.LOW_12V
            } else {
                lowSince = -1
            }
        }
        return if (upMs - startUp >= mostMs) Stop.TIME else Stop.NONE
    }

    companion object {
        const val LEAST_VOLTS = 12.8
        const val LEAST_BATTERY = 15.0
        private const val PATIENCE_MS = 60_000L

        /** Without a voltage it never begins. */
        fun mayStart(volts: Double?, batteryPct: Double?): Boolean =
            volts != null && volts >= LEAST_VOLTS && (batteryPct == null || batteryPct > LEAST_BATTERY)
    }
}
