// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.nav.Json
import io.github.afropsycho.bydtriptracker.core.nav.Place

/** Home, work and the last destinations. Kept on the device only. */
class SavedPlaces(context: Context) {
    private val sp = (context.applicationContext ?: context).getSharedPreferences("places", Context.MODE_PRIVATE)

    var home: Place?
        get() = read("home").firstOrNull()
        set(v) = write("home", listOfNotNull(v))

    var work: Place?
        get() = read("work").firstOrNull()
        set(v) = write("work", listOfNotNull(v))

    val recent: List<Place> get() = read("recent")

    fun addRecent(p: Place) =
        write("recent", (listOf(p) + recent.filter { it.lat != p.lat || it.lon != p.lon }).take(MAX_RECENT))

    fun clearRecent() = write("recent", emptyList())

    private fun read(key: String): List<Place> = try {
        Json.parse(sp.getString(key, null) ?: "[]").list.mapNotNull { j ->
            Place(j["n"].text, j["d"].text, j["la"].number ?: return@mapNotNull null, j["lo"].number ?: return@mapNotNull null)
        }
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private fun write(key: String, places: List<Place>) {
        val s = places.joinToString(",", "[", "]") {
            "{\"n\":${Json.quote(it.name)},\"d\":${Json.quote(it.detail)},\"la\":${it.lat},\"lo\":${it.lon}}"
        }
        sp.edit().putString(key, s).apply()
    }

    private companion object {
        const val MAX_RECENT = 12
    }
}
