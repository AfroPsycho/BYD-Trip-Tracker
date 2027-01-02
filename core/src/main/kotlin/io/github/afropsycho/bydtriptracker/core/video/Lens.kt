// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How the car's four fisheye cameras bend the world, and how that is undone. A ray that comes in at the angle
 * t from the middle lands F·(t + K1·t³ + K2·t⁵) away from it, in half widths of the picture. The flat picture
 * is a Pannini projection: upright lines stay upright and straight, and the sides are not pulled apart as much
 * as in an ordinary flat picture this wide.
 */
object Lens {
    // Found from the horizon over the sea, as the front and the right camera of a Seal U see it.
    const val F = 0.62
    const val K1 = -0.04
    const val K2 = 0.0

    /** Height to width of a pixel. */
    const val SQUEEZE = 1.0

    /** 0 is the ordinary flat picture, 1 the softest. */
    const val SOFT = 0.5

    /** How far to the side the flat picture goes, as the half width of the projection. */
    const val SPAN = 1.9

    /** The cameras look down at the ground around the car. The flat picture looks up by this much more, in radians. */
    const val LIFT_FRONT = 0.18
    const val LIFT_REAR = 0.24
    const val LIFT_SIDE = 0.32

    /** From a place in the flat picture to the place in the recorded one. Both -1..1 to the right and, for 4:3, -0.75..0.75 up. */
    fun source(x: Double, y: Double, lift: Double = 0.0, span: Double = SPAN): Pair<Double, Double> {
        val px = x * span
        val py = y * span
        val d1 = SOFT + 1
        val k = px * px / (d1 * d1)
        val c = (-k * SOFT + sqrt(k * k * SOFT * SOFT - (k + 1) * (k * SOFT * SOFT - 1))) / (k + 1)
        val s = d1 / (SOFT + c)
        // The ray, not of length one.
        val rx = px / s
        val ry = py / s * cos(lift) + c * sin(lift)
        val ahead = c * cos(lift) - py / s * sin(lift)
        val across = hypot(rx, ry)
        if (across < 1e-9) return 0.0 to 0.0
        val t = atan2(across, ahead)
        val r = F * (t + K1 * t * t * t + K2 * t * t * t * t * t)
        return rx / across * r to ry / across * r * SQUEEZE
    }

    /**
     * For a picture of all four cameras, [w] wide and [h] high: for every point the number of the point to take
     * instead, or -1 for black.
     */
    fun map(w: Int, h: Int): IntArray {
        val cw = w / 2
        val ch = h / 2
        val out = IntArray(w * h) { -1 }
        for (cell in 0 until 4) {
            val lift = if (cell == 0) LIFT_FRONT else if (cell == 1) LIFT_REAR else LIFT_SIDE
            val left = cell % 2 * cw
            val top = cell / 2 * ch
            for (y in 0 until ch) for (x in 0 until cw) {
                val (sx, sy) = source((x + 0.5) / cw * 2 - 1, -((y + 0.5) / ch * 2 - 1) * 0.75, lift)
                val ix = ((sx + 1) / 2 * cw).toInt()
                val iy = ((1 - sy / 0.75) / 2 * ch).toInt()
                if (sx > -1 && sy < 0.75 && ix < cw && iy < ch) out[(top + y) * w + left + x] = (top + iy) * w + left + ix
            }
        }
        return out
    }

    /** The same for the graphics chip, and the choice of the camera: front and rear above, left and right below. */
    val SHADER = """
        varying vec2 uv;
        uniform mat4 turn;
        uniform float one;
        uniform float flat_;
        uniform float span;
        uniform vec4 lens;
        void main() {
            vec2 cell;
            vec2 p;
            if (one > 0.5) {
                float n = one - 1.0;
                cell = vec2(mod(n, 2.0), n < 1.5 ? 1.0 : 0.0);
                p = uv;
            } else {
                cell = step(0.5, uv);
                p = uv * 2.0 - cell;
            }
            if (flat_ > 0.5) {
                vec2 o = (p * 2.0 - 1.0) * vec2(1.0, 0.75) * span;
                float d = $SOFT;
                float k = o.x * o.x / ((d + 1.0) * (d + 1.0));
                float c = (-k * d + sqrt(k * k * d * d - (k + 1.0) * (k * d * d - 1.0))) / (k + 1.0);
                vec2 e = o * (d + c) / (d + 1.0);
                float up = cell.y > 0.5 ? (cell.x < 0.5 ? $LIFT_FRONT : $LIFT_REAR) : $LIFT_SIDE;
                vec2 ray = vec2(e.x, e.y * cos(up) + c * sin(up));
                float ahead = c * cos(up) - e.y * sin(up);
                float across = max(length(ray), 0.00001);
                float t = atan(across, ahead);
                float r = lens.x * (t + lens.y * t * t * t + lens.z * t * t * t * t * t);
                vec2 q = ray / across * r * vec2(1.0, lens.w);
                p = q / vec2(1.0, 0.75) * 0.5 + 0.5;
            }
            if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) {
                gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
            } else {
                vec2 f = (cell + clamp(p, 0.003, 0.997)) * 0.5;
                gl_FragColor = vec4(texture2D(video, (turn * vec4(f, 0.0, 1.0)).xy).rgb, 1.0);
            }
        }
    """
}
