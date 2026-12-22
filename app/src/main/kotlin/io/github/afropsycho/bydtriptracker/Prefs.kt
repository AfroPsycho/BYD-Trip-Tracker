// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.DetectorConfig

/** Settings, kept in plain SharedPreferences. Nothing here leaves the device. */
class Prefs(context: Context) {
    private val sp = (context.applicationContext ?: context).getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** "auto" (Turkish when the system is Turkish, otherwise English), "tr" or "en". */
    var language: String
        get() = sp.getString("language", "auto") ?: "auto"
        set(v) = sp.edit().putString("language", v).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("autoStart", true)
        set(v) = sp.edit().putBoolean("autoStart", v).apply()

    /** Price of one kWh in TL. 0 means unknown: no electricity cost is shown. */
    var electricPrice: Float
        get() = sp.getFloat("electricPrice", 0f)
        set(v) = sp.edit().putFloat("electricPrice", v).apply()

    /** Price of one litre of fuel in TL. 0 means unknown: no fuel cost is shown. */
    var fuelPrice: Float
        get() = sp.getFloat("fuelPrice", 0f)
        set(v) = sp.edit().putFloat("fuelPrice", v).apply()

    /** Two trips are suggested for merging when the second starts within this many hours. */
    var mergeGapHours: Int
        get() = sp.getInt("mergeGapHours", 4)
        set(v) = sp.edit().putInt("mergeGapHours", v).apply()

    /** ...and within this many metres of where the first one ended. */
    var mergeDistanceM: Int
        get() = sp.getInt("mergeDistanceM", 300)
        set(v) = sp.edit().putInt("mergeDistanceM", v).apply()

    /** A trip ends after the car has stood still this many minutes. */
    var endStillMinutes: Int
        get() = sp.getInt("endStillMinutes", 10)
        set(v) = sp.edit().putInt("endStillMinutes", v).apply()

    /** Empty: OpenStreetMap standard tiles. Otherwise a template like https://host/{z}/{x}/{y}.png */
    var tileUrl: String
        get() = sp.getString("tileUrl", "") ?: ""
        set(v) = sp.edit().putString("tileUrl", v.trim()).apply()

    /** Attribution text shown on the map for a custom tile server. */
    var tileAttribution: String
        get() = sp.getString("tileAttribution", "") ?: ""
        set(v) = sp.edit().putString("tileAttribution", v.trim()).apply()

    var setupSeen: Boolean
        get() = sp.getBoolean("setupSeen", false)
        set(v) = sp.edit().putBoolean("setupSeen", v).apply()

    fun detectorConfig(): DetectorConfig = DetectorConfig(endStillMs = endStillMinutes.coerceIn(1, 120) * 60_000L)
}
