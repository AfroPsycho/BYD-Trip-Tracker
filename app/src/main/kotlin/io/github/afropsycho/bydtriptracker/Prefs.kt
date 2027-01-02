// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.DetectorConfig
import io.github.afropsycho.bydtriptracker.core.Tank

/** Settings, kept in plain SharedPreferences. Nothing here leaves the device, except the TomTom key, which goes to TomTom. */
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

    /** The same at a charging station. 0: as at home. */
    var stationPrice: Float
        get() = sp.getFloat("stationPrice", 0f)
        set(v) = sp.edit().putFloat("stationPrice", v).apply()

    /** Where the charge of the stop that began at [startMs] happened, when it was chosen by hand. */
    fun chargedAtHome(startMs: Long): Boolean? = if (sp.contains("charge:$startMs")) sp.getBoolean("charge:$startMs", true) else null

    fun setChargedAtHome(startMs: Long, home: Boolean) = sp.edit().putBoolean("charge:$startMs", home).apply()

    /** "dark", "light", or "auto" for what the car itself shows. */
    var theme: String
        get() = sp.getString("theme", "dark") ?: "dark"
        set(v) = sp.edit().putString("theme", v).apply()

    /** Price of one litre of fuel in TL. 0 means unknown: no fuel cost is shown. */
    var fuelPrice: Float
        get() = sp.getFloat("fuelPrice", 0f)
        set(v) = sp.edit().putFloat("fuelPrice", v).apply()

    /** Usable battery size in kWh. The small Seal U DM-i pack: 52 Ah, as the car itself reports. */
    var batteryKwh: Float
        get() = sp.getFloat("batteryKwh", 18.3f)
        set(v) = sp.edit().putFloat("batteryKwh", v).apply()

    var fuelTankL: Float
        get() = sp.getFloat("fuelTankL", 60f)
        set(v) = sp.edit().putFloat("fuelTankL", v).apply()

    val tank: Tank get() = Tank(batteryKwh.toDouble(), fuelTankL.toDouble())

    /** Two trips are suggested for merging when the second starts within this many hours. */
    var mergeGapHours: Int
        get() = sp.getInt("mergeGapHours", 4)
        set(v) = sp.edit().putInt("mergeGapHours", v).apply()

    /** ...and within this many metres of where the first one ended. */
    var mergeDistanceM: Int
        get() = sp.getInt("mergeDistanceM", 300)
        set(v) = sp.edit().putInt("mergeDistanceM", v).apply()

    /** A drive that starts this many minutes after P, with the car never switched off, joins the one before it. 0: never. */
    var autoMergeMinutes: Int
        get() = sp.getInt("autoMergeMinutes", 15)
        set(v) = sp.edit().putInt("autoMergeMinutes", v).apply()

    /** Only when the gear cannot be read: a trip ends after the car has stood still this many minutes. */
    var endStillMinutes: Int
        get() = sp.getInt("endStillMinutes", 10).coerceIn(MIN_STILL_MINUTES, 120)
        set(v) = sp.edit().putInt("endStillMinutes", v).apply()

    /** Empty: OpenStreetMap standard tiles. Otherwise a template like https://host/{z}/{x}/{y}.png */
    var tileUrl: String
        get() = sp.getString("tileUrl", "") ?: ""
        set(v) = sp.edit().putString("tileUrl", v.trim()).apply()

    /** Attribution text shown on the map for a custom tile server. */
    var tileAttribution: String
        get() = sp.getString("tileAttribution", "") ?: ""
        set(v) = sp.edit().putString("tileAttribution", v.trim()).apply()

    /** The person's own TomTom key. Empty: the open services find places and routes. */
    var tomTomKey: String
        get() = sp.getString("tomTomKey", "") ?: ""
        set(v) = sp.edit().putString("tomTomKey", v.filterNot { it.isWhitespace() }).apply()

    /** Draw the navigation map with TomTom's own tiles instead of OpenFreeMap. */
    var tomTomMap: Boolean
        get() = sp.getBoolean("tomTomMap", false)
        set(v) = sp.edit().putBoolean("tomTomMap", v).apply()

    var navMuted: Boolean
        get() = sp.getBoolean("navMuted", false)
        set(v) = sp.edit().putBoolean("navMuted", v).apply()

    /** Stop the music while a sentence is spoken, instead of only turning it down. */
    var voicePausesMusic: Boolean
        get() = sp.getBoolean("voicePausesInstead", false)
        set(v) = sp.edit().putBoolean("voicePausesInstead", v).apply()

    /** Use the car's own channel for navigation sound. */
    var voiceNavChannel: Boolean
        get() = sp.getBoolean("voiceNavChannel", true)
        set(v) = sp.edit().putBoolean("voiceNavChannel", v).apply()

    /** Show guidance on the instrument cluster too. Off until the person has tried it standing. */
    var clusterCard: Boolean
        get() = sp.getBoolean("clusterCard", false)
        set(v) = sp.edit().putBoolean("clusterCard", v).apply()

    /** Draw our own map there instead of BYD's card with the arrow. */
    var clusterMap: Boolean
        get() = sp.getBoolean("clusterMap", true)
        set(v) = sp.edit().putBoolean("clusterMap", v).apply()

    /** The map there also without guidance. */
    var clusterAlways: Boolean
        get() = sp.getBoolean("clusterAlways", false)
        set(v) = sp.edit().putBoolean("clusterAlways", v).apply()

    /** The small map over other apps is open, and where it is, as a FloatBox. */
    var floatingMap: Boolean
        get() = sp.getBoolean("floatingMap", false)
        set(v) = sp.edit().putBoolean("floatingMap", v).apply()

    var floatingMapBox: String?
        get() = sp.getString("floatingMapBox", null)
        set(v) = sp.edit().putString("floatingMapBox", v).apply()

    /** How videos were last watched: with the map, with the picture, and which camera (0 is all four). */
    var videoMap: Boolean
        get() = sp.getBoolean("videoMap", true)
        set(v) = sp.edit().putBoolean("videoMap", v).apply()

    var videoPicture: Boolean
        get() = sp.getBoolean("videoPicture", true)
        set(v) = sp.edit().putBoolean("videoPicture", v).apply()

    var videoCamera: Int
        get() = sp.getInt("videoCamera", 0).coerceIn(0, 4)
        set(v) = sp.edit().putInt("videoCamera", v).apply()

    /** The folder picked last for exported videos, as a document tree address. */
    var exportFolder: String
        get() = sp.getString("exportFolder", "") ?: ""
        set(v) = sp.edit().putString("exportFolder", v).apply()

    var setupSeen: Boolean
        get() = sp.getBoolean("setupSeen", false)
        set(v) = sp.edit().putBoolean("setupSeen", v).apply()

    fun detectorConfig(): DetectorConfig = DetectorConfig(endStillMs = endStillMinutes * 60_000L)

    /** Merge suggestions the person turned down, as [mergeKey]. */
    val dismissedMerges: Set<String>
        get() = sp.getStringSet("dismissedMerges", emptySet())?.toSet() ?: emptySet()

    fun dismissMerge(firstId: Long, secondId: Long) =
        sp.edit().putStringSet("dismissedMerges", dismissedMerges + mergeKey(firstId, secondId)).apply()

    companion object {
        /** Shorter than this and a long red light could end a trip. */
        const val MIN_STILL_MINUTES = 5

        fun mergeKey(firstId: Long, secondId: Long) = "$firstId-$secondId"
    }
}
