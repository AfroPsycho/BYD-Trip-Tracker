// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import kotlin.math.roundToInt

/** How calmly a drive went: hard braking and hard accelerating, and a score out of them. */
data class DriveStyle(val brakes: Int, val launches: Int) {
    operator fun plus(o: DriveStyle) = DriveStyle(brakes + o.brakes, launches + o.launches)

    /**
     * 0 to 100. Counted per 10 km, each hard braking costs 10 points and each hard acceleration 6, so that long
     * and short drives compare. A drive under 10 km counts as 10. Null for less than one kilometre.
     */
    fun score(distanceM: Double): Int? {
        if (distanceM < LEAST_M) return null
        val per = maxOf(distanceM, PER_M) / PER_M
        return (100 - (brakes * BRAKE_POINTS + launches * LAUNCH_POINTS) / per).roundToInt().coerceIn(0, 100)
    }

    companion object {
        /** In m/s², over about two seconds. Ordinary town driving stays below 2.5. */
        const val BRAKE = 3.5
        const val LAUNCH = 3.0
        const val BRAKE_POINTS = 10
        const val LAUNCH_POINTS = 6
        private const val PER_M = 10_000.0
        private const val LEAST_M = 1_000.0

        /** From the speed over time. Each braking counts once, however long it lasts. */
        fun of(tMs: LongArray, speedKmh: DoubleArray): DriveStyle {
            var brakes = 0
            var launches = 0
            var braking = false
            var launching = false
            var j = 0
            for (i in 1 until tMs.size) {
                // A hole in the recording says nothing about what happened in it.
                if (tMs[i] - tMs[i - 1] > 3_000 || tMs[i] <= tMs[i - 1]) {
                    j = i
                    braking = false
                    launching = false
                    continue
                }
                while (j + 1 < i && tMs[i] - tMs[j + 1] >= 1_500) j++
                val dt = (tMs[i] - tMs[j]) / 1000.0
                if (dt < 1.5) continue
                val a = (speedKmh[i] - speedKmh[j]) / 3.6 / dt
                if (!braking && a <= -BRAKE) {
                    braking = true
                    brakes++
                } else if (braking && a > -BRAKE / 2) {
                    braking = false
                }
                if (!launching && a >= LAUNCH) {
                    launching = true
                    launches++
                } else if (launching && a < LAUNCH / 2) {
                    launching = false
                }
            }
            return DriveStyle(brakes, launches)
        }
    }
}
