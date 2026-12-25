// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import io.github.afropsycho.bydtriptracker.core.nav.Maneuver

/** The arrow for an instruction, drawn to fill a square. */
@Composable
fun ManeuverArrow(maneuver: Maneuver, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        when (maneuver) {
            Maneuver.DEPART, Maneuver.STRAIGHT -> turn(0f, color)
            Maneuver.KEEP_LEFT, Maneuver.SLIGHT_LEFT, Maneuver.EXIT_LEFT -> turn(-45f, color)
            Maneuver.KEEP_RIGHT, Maneuver.SLIGHT_RIGHT, Maneuver.EXIT_RIGHT, Maneuver.MERGE -> turn(45f, color)
            Maneuver.LEFT -> turn(-90f, color)
            Maneuver.RIGHT -> turn(90f, color)
            Maneuver.SHARP_LEFT -> turn(-135f, color)
            Maneuver.SHARP_RIGHT -> turn(135f, color)
            Maneuver.U_TURN -> uTurn(color)
            Maneuver.ROUNDABOUT -> roundabout(color)
            Maneuver.FERRY, Maneuver.WAYPOINT, Maneuver.ARRIVE -> flag(color)
        }
    }
}

private fun DrawScope.line() = Stroke(size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.head(tip: Offset, angle: Float, color: Color) {
    val a = size.minDimension * 0.2f
    rotate(angle, tip) {
        val p = Path().apply {
            moveTo(tip.x, tip.y - a * 0.6f)
            lineTo(tip.x - a, tip.y + a)
            lineTo(tip.x + a, tip.y + a)
            close()
        }
        drawPath(p, color)
    }
}

/** Up from the bottom, then away at [angle] degrees from straight on; to the right when positive. */
private fun DrawScope.turn(angle: Float, color: Color) {
    val s = size.minDimension
    val rad = Math.toRadians(angle.toDouble())
    val bend = Offset(s * (0.5f - 0.18f * Math.signum(angle)), if (angle == 0f) s * 0.5f else s * 0.48f)
    val reach = if (angle == 0f) s * 0.28f else s * 0.4f
    val tip = Offset(bend.x + (Math.sin(rad) * reach).toFloat(), bend.y - (Math.cos(rad) * reach).toFloat())
    val p = Path().apply {
        moveTo(bend.x, s * 0.92f)
        lineTo(bend.x, bend.y)
        lineTo(tip.x, tip.y)
    }
    drawPath(p, color, style = line())
    head(tip, angle, color)
}

private fun DrawScope.uTurn(color: Color) {
    val s = size.minDimension
    val p = Path().apply {
        moveTo(s * 0.72f, s * 0.92f)
        lineTo(s * 0.72f, s * 0.4f)
        arcTo(Rect(s * 0.3f, s * 0.18f, s * 0.72f, s * 0.6f), 0f, -180f, false)
        lineTo(s * 0.3f, s * 0.62f)
    }
    drawPath(p, color, style = line())
    head(Offset(s * 0.3f, s * 0.66f), 180f, color)
}

private fun DrawScope.roundabout(color: Color) {
    val s = size.minDimension
    drawCircle(color, s * 0.2f, Offset(s * 0.45f, s * 0.42f), style = line())
    drawLine(color, Offset(s * 0.45f, s * 0.64f), Offset(s * 0.45f, s * 0.92f), s * 0.12f, StrokeCap.Round)
    drawLine(color, Offset(s * 0.66f, s * 0.42f), Offset(s * 0.78f, s * 0.42f), s * 0.12f, StrokeCap.Round)
    head(Offset(s * 0.82f, s * 0.42f), 90f, color)
}

private fun DrawScope.flag(color: Color) {
    val s = size.minDimension
    drawLine(color, Offset(s * 0.3f, s * 0.12f), Offset(s * 0.3f, s * 0.92f), s * 0.09f, StrokeCap.Round)
    val p = Path().apply {
        moveTo(s * 0.34f, s * 0.12f)
        lineTo(s * 0.82f, s * 0.31f)
        lineTo(s * 0.34f, s * 0.5f)
        close()
    }
    drawPath(p, color)
}
