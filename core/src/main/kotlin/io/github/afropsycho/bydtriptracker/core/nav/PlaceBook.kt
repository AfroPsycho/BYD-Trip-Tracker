// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import io.github.afropsycho.bydtriptracker.core.Geo

/** A saved place. Two places with the same [id] are the same place; it follows from the name. */
data class SavedPlace(val id: String, val name: String, val lat: Double, val lon: Double) {
    fun toPlace() = Place(name, "", lat, lon)
}

object PlaceNames {
    const val HOME = "home"
    const val WORK = "work"
    const val MAX_LENGTH = 40

    private val HOME_NAMES = setOf("ev", "evim", "home")
    private val WORK_NAMES = setOf("is", "isim", "is yeri", "is yerim", "isyeri", "isyerim", "work")
    private const val ACCENTS = "ışğçöüâîû"
    private const val PLAIN = "isgcouaiu"
    private val SIGNS = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, without accents, signs or double spaces: "İş Yeri" and "is yeri" are the same. */
    fun plain(name: String): String = name.replace('I', 'ı').replace("İ", "i").lowercase(java.util.Locale.ROOT)
        .map { c -> ACCENTS.indexOf(c).let { if (it < 0) c else PLAIN[it] } }.joinToString("")
        .replace(Regex("['’`]"), "").replace(SIGNS, " ").trim()

    /** The Telegram bot has the same rules, in bot/src/names.js. Empty when the name has no letter or digit. */
    fun id(name: String): String = when (val p = plain(name)) {
        in HOME_NAMES -> HOME
        in WORK_NAMES -> WORK
        else -> p.replace(' ', '-')
    }
}

/** Something changed in the car that the bot has not confirmed yet. */
data class PlaceChange(val seq: Long, val op: Op, val place: SavedPlace) {
    /** [ADD] is for places from before pairing: it never replaces one that the bot already has. */
    enum class Op { PUT, ADD, DELETE }
}

/**
 * The saved places, kept the same in the car and in the Telegram bot. The bot's list counts; what was
 * changed in the car goes to the bot first and stays on top of its list until the bot has it.
 * Every function returns a new book.
 */
data class PlaceBook(
    val places: List<SavedPlace> = emptyList(),
    /** Which version of the bot's list this is; 0 when there is none yet. */
    val rev: Long = 0,
    /** Empty while there is no bot. */
    val pending: List<PlaceChange> = emptyList(),
    val paired: Boolean = false,
    val nextSeq: Long = 1,
) {
    operator fun get(id: String): SavedPlace? = places.firstOrNull { it.id == id }

    /** The saved place closest to here, not further than [withinM]. */
    fun near(lat: Double, lon: Double, withinM: Double): SavedPlace? =
        places.map { it to Geo.distanceM(lat, lon, it.lat, it.lon) }.filter { it.second <= withinM }.minByOrNull { it.second }?.first

    fun put(name: String, lat: Double, lon: Double): PlaceBook {
        val shown = name.trim().take(PlaceNames.MAX_LENGTH)
        val id = PlaceNames.id(shown)
        if (id.isEmpty()) return this
        return change(PlaceChange.Op.PUT, SavedPlace(id, shown, lat, lon))
    }

    fun delete(id: String): PlaceBook = get(id)?.let { change(PlaceChange.Op.DELETE, it) } ?: this

    /** Unchanged when the name is unusable or belongs to another place. */
    fun rename(id: String, name: String): PlaceBook {
        val p = get(id) ?: return this
        val to = PlaceNames.id(name.trim().take(PlaceNames.MAX_LENGTH))
        if (to.isEmpty() || to != id && get(to) != null) return this
        return (if (to == id) this else delete(id)).put(name, p.lat, p.lon)
    }

    /** A bot was paired: it gets everything it does not have, and its list is asked for. */
    fun pair(): PlaceBook {
        var seq = nextSeq
        return copy(rev = 0, paired = true, pending = places.map { PlaceChange(seq++, PlaceChange.Op.ADD, it) }, nextSeq = seq)
    }

    fun unpair(): PlaceBook = copy(rev = 0, paired = false, pending = emptyList())

    /** The bot has everything up to [sentSeq]. [list] is its list when it is newer than ours. */
    fun synced(sentSeq: Long, newRev: Long, list: List<SavedPlace>?): PlaceBook {
        val left = pending.filter { it.seq > sentSeq }
        return copy(places = left.fold(list ?: places, ::applied), rev = newRev, pending = left)
    }

    private fun change(op: PlaceChange.Op, p: SavedPlace): PlaceBook {
        val c = PlaceChange(nextSeq, op, p)
        return copy(
            places = applied(places, c),
            pending = if (paired) pending.filter { it.place.id != p.id } + c else emptyList(),
            nextSeq = nextSeq + 1,
        )
    }

    private fun applied(list: List<SavedPlace>, c: PlaceChange): List<SavedPlace> = when {
        c.op == PlaceChange.Op.DELETE -> list.filter { it.id != c.place.id }
        list.none { it.id == c.place.id } -> list + c.place
        c.op == PlaceChange.Op.ADD -> list
        else -> list.map { if (it.id == c.place.id) c.place else it }
    }
}
