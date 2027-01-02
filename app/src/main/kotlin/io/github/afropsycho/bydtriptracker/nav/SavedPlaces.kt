// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.nav.Json
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.PlaceBook
import io.github.afropsycho.bydtriptracker.core.nav.PlaceChange
import io.github.afropsycho.bydtriptracker.core.nav.SavedPlace
import io.github.afropsycho.bydtriptracker.core.nav.Stops
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The last destinations. Kept on the device only. */
class RecentPlaces(context: Context) {
    private val sp = (context.applicationContext ?: context).getSharedPreferences("places", Context.MODE_PRIVATE)

    val all: List<Place> get() = Stops.fromJson(sp.getString("recent", null))

    fun add(places: List<Place>) {
        val new = places.asReversed()
        write((new + all.filter { old -> new.none { it.lat == old.lat && it.lon == old.lon } }).take(MAX_RECENT))
    }

    fun clear() = write(emptyList())

    private fun write(places: List<Place>) = sp.edit().putString("recent", Stops.toJson(places)).apply()

    private companion object {
        const val MAX_RECENT = 12
    }
}

/** The places saved under a name, home and work among them. The Telegram bot, when paired, has the same list. */
object PlaceStore {
    private val _book = MutableStateFlow(PlaceBook())
    val book: StateFlow<PlaceBook> = _book.asStateFlow()

    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val sp = prefs(context)
        val saved = sp.getString("book", null)
        _book.value = if (saved != null) read(saved) else beforeBook(context)
    }

    @Synchronized
    fun update(context: Context, change: (PlaceBook) -> PlaceBook) {
        load(context)
        val new = change(_book.value)
        if (new == _book.value) return
        _book.value = new
        prefs(context).edit().putString("book", write(new)).apply()
        MapWidget.refresh(context)
    }

    private fun prefs(context: Context) =
        (context.applicationContext ?: context).getSharedPreferences("places", Context.MODE_PRIVATE)

    /** Until 0.4.1 there were only home and work, saved with the name of their address. */
    private fun beforeBook(context: Context): PlaceBook {
        var b = PlaceBook()
        for ((key, name) in listOf("home" to "Ev", "work" to "İş")) {
            Stops.fromJson(prefs(context).getString(key, null)).firstOrNull()?.let { b = b.put(name, it.lat, it.lon) }
        }
        return b
    }

    private fun json(p: SavedPlace) = "{\"id\":${Json.quote(p.id)},\"n\":${Json.quote(p.name)},\"la\":${p.lat},\"lo\":${p.lon}}"

    private fun place(j: Json): SavedPlace? {
        val lat = j["la"].number ?: return null
        val lon = j["lo"].number ?: return null
        return SavedPlace(j["id"].text, j["n"].text, lat, lon)
    }

    private fun write(b: PlaceBook): String {
        val pending = b.pending.joinToString(",") { "{\"s\":${it.seq},\"op\":${it.op.ordinal},\"p\":${json(it.place)}}" }
        return "{\"rev\":${b.rev},\"paired\":${b.paired},\"next\":${b.nextSeq},\"places\":[${b.places.joinToString(",") { json(it) }}],\"pending\":[$pending]}"
    }

    private fun read(s: String): PlaceBook = try {
        val j = Json.parse(s)
        PlaceBook(
            places = j["places"].list.mapNotNull { place(it) },
            rev = j["rev"].number?.toLong() ?: 0,
            pending = j["pending"].list.mapNotNull {
                PlaceChange(
                    it["s"].number?.toLong() ?: return@mapNotNull null,
                    PlaceChange.Op.values().getOrNull(it["op"].int ?: -1) ?: return@mapNotNull null,
                    place(it["p"]) ?: return@mapNotNull null,
                )
            },
            paired = j["paired"].isTrue,
            nextSeq = j["next"].number?.toLong() ?: 1,
        )
    } catch (_: IllegalArgumentException) {
        PlaceBook()
    }
}
