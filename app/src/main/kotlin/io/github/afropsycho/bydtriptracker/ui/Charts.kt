// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

/**
 * A line chart over the drive axis (time without breaks) with a cursor line and an optional
 * highlighted range. Tapping or dragging asks the caller to move the cursor.
 */
@Composable
fun LineChart(
    title: String,
    valueText: String,
    axis: LongArray,
    values: DoubleArray,
    axisLength: Long,
    cursorAxis: Long,
    range: LongRange?,
    color: Color,
    modifier: Modifier = Modifier,
    onSeek: (Long) -> Unit,
) {
    Column(modifier.background(AppColors.Panel).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(title, fontSize = 12.sp, color = AppColors.Muted, modifier = Modifier.weight(1f))
            Text(valueText, fontSize = 12.sp, color = color)
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(axisLength) {
                    detectTapGestures { o ->
                        if (axisLength > 0) onSeek((axisLength * (o.x / size.width)).toLong().coerceIn(0, axisLength))
                    }
                }
                .pointerInput(axisLength) {
                    detectHorizontalDragGestures { change, _ ->
                        if (axisLength > 0) {
                            onSeek((axisLength * (change.position.x / size.width)).toLong().coerceIn(0, axisLength))
                        }
                    }
                },
        ) {
            if (axisLength <= 0 || axis.isEmpty()) return@Canvas
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (v in values) if (!v.isNaN()) {
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
            if (lo > hi) return@Canvas
            if (hi - lo < 1e-6) {
                hi += 1.0
                lo -= 1.0
            }
            val pad = (hi - lo) * 0.08
            lo -= pad
            hi += pad
            val w = size.width
            val h = size.height

            if (range != null) {
                val x0 = (range.first.toDouble() / axisLength * w).toFloat()
                val x1 = (range.last.toDouble() / axisLength * w).toFloat()
                drawRect(AppColors.Text.copy(alpha = 0.10f), Offset(x0, 0f), Size(max(1f, x1 - x0), h))
            }

            // One point per pixel column at most.
            val step = max(1, axis.size / max(1, w.toInt()))
            val path = Path()
            var started = false
            var i = 0
            while (i < axis.size) {
                val v = values[i]
                if (!v.isNaN()) {
                    val x = (axis[i].toDouble() / axisLength * w).toFloat()
                    val y = (h - ((v - lo) / (hi - lo) * h)).toFloat()
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else {
                        path.lineTo(x, y)
                    }
                }
                i += step
            }
            drawPath(path, color, style = Stroke(width = 3f))

            val cx = (cursorAxis.toDouble() / axisLength * w).toFloat()
            drawLine(AppColors.Text, Offset(cx, 0f), Offset(cx, h), strokeWidth = 2f)
        }
    }
}

@Composable
fun ChartPlaceholder(text: String, modifier: Modifier = Modifier) {
    Column(modifier.background(AppColors.Panel).padding(8.dp)) {
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
