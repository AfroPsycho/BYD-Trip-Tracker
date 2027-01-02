// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

/**
 * Where the floating map is and how big, as parts of the screen from 0 to 1, so that it fits again
 * when the screen has another size or is turned.
 */
data class FloatBox(val x: Double = 0.62, val y: Double = 0.06, val w: Double = 0.34, val h: Double = 0.5) {
    /** In pixels: left, top, width, height. Always wholly on the screen. */
    fun on(screenW: Int, screenH: Int): IntArray {
        val b = fitted()
        return intArrayOf((b.x * screenW).toInt(), (b.y * screenH).toInt(), (b.w * screenW).toInt(), (b.h * screenH).toInt())
    }

    fun moved(dx: Double, dy: Double) = copy(x = x + dx, y = y + dy).fitted()

    /** The corner at the bottom right is pulled; the other one stays. */
    fun resized(dw: Double, dh: Double): FloatBox {
        val b = fitted()
        return b.copy(w = (b.w + dw).coerceIn(MIN_W, maxOf(MIN_W, 1 - b.x)), h = (b.h + dh).coerceIn(MIN_H, maxOf(MIN_H, 1 - b.y))).fitted()
    }

    fun fitted(): FloatBox {
        val nw = sane(w, 0.34).coerceIn(MIN_W, 1.0)
        val nh = sane(h, 0.5).coerceIn(MIN_H, 1.0)
        return FloatBox(sane(x, 0.0).coerceIn(0.0, 1 - nw), sane(y, 0.0).coerceIn(0.0, 1 - nh), nw, nh)
    }

    private fun sane(v: Double, other: Double) = if (v.isNaN() || v.isInfinite()) other else v

    override fun toString() = "$x;$y;$w;$h"

    companion object {
        const val MIN_W = 0.2
        const val MIN_H = 0.3

        fun parse(s: String?): FloatBox {
            val n = s?.split(";")?.mapNotNull { it.toDoubleOrNull() } ?: return FloatBox()
            return if (n.size == 4) FloatBox(n[0], n[1], n[2], n[3]).fitted() else FloatBox()
        }
    }
}
