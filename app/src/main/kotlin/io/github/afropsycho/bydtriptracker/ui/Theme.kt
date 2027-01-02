// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.github.afropsycho.bydtriptracker.Prefs

/** The colours of the screens, dark or light. Reading one inside a screen draws it again when the theme changes. */
object AppColors {
    /** See [Prefs.theme]. */
    var theme by mutableStateOf("dark")
    internal var light by mutableStateOf(false)

    private fun of(dark: Long, day: Long) = Color(if (light) day else dark)

    val Bg get() = of(0xFF0F1418, 0xFFE9EEF2)
    val Panel get() = of(0xFF182027, 0xFFFFFFFF)
    val PanelHigh get() = of(0xFF212C35, 0xFFD5DFE7)
    val Text get() = of(0xFFFFFFFF, 0xFF10181E)
    val Accent get() = of(0xFF3DDC97, 0xFF00784A)
    val Warn get() = of(0xFFFFB454, 0xFF9A5200)
    val Danger get() = of(0xFFFF5A5F, 0xFFC4262C)
    /** Labels and side notes: softer than the text, still easy to read on the panels in daylight. */
    val Muted get() = of(0xFFC3D0DA, 0xFF465661)
    val Speed get() = of(0xFF5BB8FF, 0xFF0B63B0)
    val Altitude get() = of(0xFFC49BFF, 0xFF7440BF)
    val Power get() = of(0xFFFFB454, 0xFF9A5200)
    val Battery get() = of(0xFF3DDC97, 0xFF00784A)
}

private fun scheme() = if (AppColors.light) {
    lightColorScheme(
        primary = AppColors.Accent,
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBDEBD5),
        onPrimaryContainer = Color(0xFF00351F),
        secondary = AppColors.Speed,
        secondaryContainer = Color(0xFFBDEBD5),
        onSecondaryContainer = Color(0xFF00351F),
        background = AppColors.Bg,
        onBackground = AppColors.Text,
        surface = AppColors.Panel,
        onSurface = AppColors.Text,
        surfaceVariant = AppColors.PanelHigh,
        onSurfaceVariant = AppColors.Muted,
        error = AppColors.Danger,
    )
} else {
    darkColorScheme(
        primary = AppColors.Accent,
        onPrimary = Color(0xFF00210F),
        primaryContainer = Color(0xFF0F4D33),
        onPrimaryContainer = Color(0xFFBFFFE0),
        secondary = AppColors.Speed,
        background = AppColors.Bg,
        onBackground = AppColors.Text,
        surface = AppColors.Panel,
        onSurface = AppColors.Text,
        surfaceVariant = AppColors.PanelHigh,
        onSurfaceVariant = AppColors.Muted,
        error = AppColors.Danger,
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember { AppColors.theme = Prefs(context).theme }
    AppColors.light = AppColors.theme == "light" || AppColors.theme == "auto" && !isSystemInDarkTheme()
    val scheme = remember(AppColors.light) { scheme() }
    MaterialTheme(colorScheme = scheme) {
        // Text without a colour of its own would otherwise be black on the dark background.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
