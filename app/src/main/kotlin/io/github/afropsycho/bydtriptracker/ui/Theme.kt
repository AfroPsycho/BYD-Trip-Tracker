// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val Bg = Color(0xFF0F1418)
    val Panel = Color(0xFF182027)
    val PanelHigh = Color(0xFF212C35)
    val Accent = Color(0xFF3DDC97)
    val Warn = Color(0xFFFFB454)
    val Danger = Color(0xFFFF5A5F)
    val Muted = Color(0xFF8FA1AE)
    val Speed = Color(0xFF5BB8FF)
    val Altitude = Color(0xFFC49BFF)
    val Power = Color(0xFFFFB454)
    val Battery = Color(0xFF3DDC97)
}

private val Scheme = darkColorScheme(
    primary = AppColors.Accent,
    onPrimary = Color(0xFF00210F),
    primaryContainer = Color(0xFF0F4D33),
    onPrimaryContainer = Color(0xFFBFFFE0),
    secondary = AppColors.Speed,
    background = AppColors.Bg,
    onBackground = Color(0xFFE6EDF2),
    surface = AppColors.Panel,
    onSurface = Color(0xFFE6EDF2),
    surfaceVariant = AppColors.PanelHigh,
    onSurfaceVariant = AppColors.Muted,
    error = AppColors.Danger,
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
