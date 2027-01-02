// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.video

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * How the car's four fisheye cameras bend the world, and how that is undone. A ray that comes in at the angle
 * t from the middle lands F·(t + K1·t³ + K2·t⁵) away from it, in half widths of the picture. The flat picture
 * is a Pannini projection: upright lines stay upright and straight, and the sides are not pulled apart as much
 * as in an ordinary flat picture this wide.
 */
object Lens {
    const val F = 0.64
    const val K1 = 0.0
    const val K2 = 0.0

    /** Height to width of a pixel. */
    const val SQUEEZE = 1.0

    /** 0 is the ordinary flat picture, 1 the softest. */
    const val SOFT = 0.5

    /** How far to the side the flat picture goes, as the half width of the projection. */
    const val SPAN_ONE = 1.5
    const val SPAN_ALL = 1.5

    /** From a place in the flat picture to the place in the recorded one. Both -1..1 to the right and, for 4:3, -0.75..0.75 up. */
    fun source(x: Double, y: Double, span: Double): Pair<Double, Double> {
        val px = x * span
        val py = y * span
        val d1 = SOFT + 1
        val k = px * px / (d1 * d1)
        val c = (-k * SOFT + sqrt(k * k * SOFT * SOFT - (k + 1) * (k * SOFT * SOFT - 1))) / (k + 1)
        val s = d1 / (SOFT + c)
        // The ray, not of length one.
        val rx = px / s
        val ry = py / s
        val across = hypot(rx, ry)
        if (across < 1e-9) return 0.0 to 0.0
        val t = if (c > 1e-9) atan(across / c) else if (c < -1e-9) PI + atan(across / c) else atan2(across, c)
        val r = F * (t + K1 * t * t * t + K2 * t * t * t * t * t)
        return rx / across * r to ry / across * r * SQUEEZE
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
                vec2 ray = o * (d + c) / (d + 1.0);
                float across = max(length(ray), 0.00001);
                float t = atan(across, c);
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
