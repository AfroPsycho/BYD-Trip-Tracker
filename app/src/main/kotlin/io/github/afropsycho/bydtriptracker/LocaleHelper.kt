// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Turkish and English UI, chosen in the app and independent of the head unit's system language. */
object LocaleHelper {
    private val TR = Locale("tr", "TR")

    fun resolve(setting: String): Locale = when (setting) {
        "tr" -> TR
        "en" -> Locale.ENGLISH
        else -> if (Locale.getDefault().language == "tr") TR else Locale.ENGLISH
    }

    fun wrap(base: Context): Context {
        val locale = resolve(Prefs(base).language)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
