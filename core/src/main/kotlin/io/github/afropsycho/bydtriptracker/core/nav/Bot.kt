// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import io.github.afropsycho.bydtriptracker.core.Geo

/** A stop from the bot. [lat] and [lon] are null when the link only had a name: then it has to be searched. */
data class SentStop(val name: String, val lat: Double?, val lon: Double?)

/** Somewhere to go, sent from Telegram. */
data class SentTarget(
    val id: String,
    val stops: List<SentStop>,
    /** The first stop was the start of a route in Google Maps. */
    val fromStart: Boolean,
    /** Who sent it, when it was not the owner of the bot. */
    val from: String = "",
)

/** What became of a [SentTarget]. The names are the words of the bot's interface. */
data class TargetEvent(val target: String, val type: Type, val name: String = "", val dropped: Int = 0) {
    enum class Type { RECEIVED, STARTED, CANCELLED, CLOSED, MISSING }
}

data class SyncAnswer(
    val rev: Long,
    val places: List<SavedPlace>?,
    val target: SentTarget?,
    val locate: Boolean,
    /** The person wants the sentry on or off. */
    val sentry: Boolean? = null,
)

/** What the app and the Telegram bot say to each other. The other side is bot/src/index.js. */
object BotProtocol {
    /** "bot.example.workers.dev/" as an address without the end stroke. Null when it cannot be one; only https. */
    fun address(typed: String): String? {
        val bare = typed.filterNot { it.isWhitespace() }.removePrefix("http://").removePrefix("https://").trimEnd('/')
        return if (Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+(:\\d+)?").matches(bare)) "https://" + bare.lowercase(java.util.Locale.ROOT) else null
    }

    fun pair(code: String): String = "{\"code\":${Json.quote(code.trim())}}"

    fun parsePair(json: String): String = Json.parse(json)["token"].text

    /** [here] is only given when the bot asked for it; [parked] is where and when the car was put in P. */
    fun sync(book: PlaceBook, events: List<TargetEvent>, here: Pair<Double, Double>?, parked: Triple<Double, Double, Long>?, more: String = ""): String {
        val sb = StringBuilder("{\"rev\":${book.rev},\"changes\":[")
        book.pending.joinTo(sb, ",") { c ->
            "{\"op\":\"${c.op.name.lowercase(java.util.Locale.ROOT)}\",\"id\":${Json.quote(c.place.id)}," +
                "\"name\":${Json.quote(c.place.name)},\"lat\":${c.place.lat},\"lon\":${c.place.lon}}"
        }
        sb.append("],\"events\":[")
        events.joinTo(sb, ",") { e ->
            "{\"target\":${Json.quote(e.target)},\"type\":\"${e.type.name.lowercase(java.util.Locale.ROOT)}\"," +
                "\"name\":${Json.quote(e.name)},\"dropped\":${e.dropped}}"
        }
        sb.append("]")
        here?.let { sb.append(",\"here\":{\"lat\":${it.first},\"lon\":${it.second}}") }
        parked?.let { sb.append(",\"parked\":{\"lat\":${it.first},\"lon\":${it.second},\"at\":${it.third}}") }
        // Already JSON: what the bot may tell about the car when it is asked.
        if (more.isNotEmpty()) sb.append(",").append(more)
        return sb.append("}").toString()
    }

    fun parseSync(json: String): SyncAnswer {
        val j = Json.parse(json)
        val rev = requireNotNull(j["rev"].number) { "not the bot" }.toLong()
        val t = j["target"]
        val stops = t["stops"].list.mapNotNull { s -> s["name"].text.takeIf { it.isNotEmpty() }?.let { SentStop(it, s["lat"].number, s["lon"].number) } }
        return SyncAnswer(
            rev = rev,
            places = if (!j["places"].exists) null else j["places"].list.mapNotNull {
                SavedPlace(it["id"].text, it["name"].text, it["lat"].number ?: return@mapNotNull null, it["lon"].number ?: return@mapNotNull null)
            },
            target = if (t["id"].text.isEmpty() || stops.isEmpty()) null else SentTarget(t["id"].text, stops, t["fromStart"].isTrue, t["from"].text.take(40)),
            locate = j["locate"].isTrue,
            sentry = if (j["sentry"].exists) j["sentry"].isTrue else null,
        )
    }
}

object Stops {
    const val MAX = 10

    /** Closer than this to the car, the start of a shared route is where the car already is. */
    private const val START_M = 300.0

    /** The route begins at the car, so the start of a shared route is left out when the car is there. */
    fun withoutStart(stops: List<Place>, fromStart: Boolean, lat: Double?, lon: Double?): List<Place> =
        if (fromStart && stops.size > 1 && lat != null && lon != null && Geo.distanceM(lat, lon, stops[0].lat, stops[0].lon) < START_M) {
            stops.drop(1)
        } else {
            stops
        }

    fun toJson(stops: List<Place>): String = stops.joinToString(",", "[", "]") {
        "{\"n\":${Json.quote(it.name)},\"d\":${Json.quote(it.detail)},\"la\":${it.lat},\"lo\":${it.lon}}"
    }

    /** Empty when [json] cannot be read. */
    fun fromJson(json: String?): List<Place> = try {
        Json.parse(json ?: "[]").list.mapNotNull { j ->
            Place(j["n"].text, j["d"].text, j["la"].number ?: return@mapNotNull null, j["lo"].number ?: return@mapNotNull null)
        }
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}
