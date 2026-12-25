// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import io.github.afropsycho.bydtriptracker.core.Geo
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/** A search result. [place] is null while only the service knows where it is; then [ref] asks for it. */
data class Suggestion(
    val title: String,
    val detail: String,
    val distanceM: Double?,
    val place: Place?,
    /** "type/id" of the place at the service. */
    val ref: String = "",
)

/** One request to a map service. [body] makes it a POST. The address can hold the key: never log it. */
class ServiceRequest(val url: String, val headers: Map<String, String> = emptyMap(), val body: String? = null)

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

/** Coordinates always with a dot, also when the app runs in Turkish. */
private fun c(v: Double): String = String.format(Locale.ROOT, "%.6f", v)

private fun heading(deg: Double): Int = ((deg.roundToInt() % 360) + 360) % 360

/** Where a route is asked from. [headingDeg] is null while the car is not clearly moving. */
data class Origin(val lat: Double, val lon: Double, val headingDeg: Double?)

/** TomTom: search as you type, and routes that know the traffic. Needs the person's own free key. */
object TomTom {
    private const val PLACES = "https://api.tomtom.com/maps/orbis/places"

    private fun headers(key: String, attributes: String, session: String, lang: String) = mapOf(
        "TomTom-Api-Key" to key,
        "TomTom-Api-Version" to "3",
        "Attributes" to attributes,
        "Session-Id" to session,
        "Accept-Language" to lang,
    )

    fun suggest(key: String, query: String, lat: Double?, lon: Double?, session: String, lang: String): ServiceRequest {
        val near = if (lat != null && lon != null) {
            val p = "{\"type\":\"point\",\"coordinates\":[${c(lon)},${c(lat)}]}"
            ",\"origin\":$p,\"preferences\":{\"geometry\":$p}"
        } else {
            ""
        }
        val types = "\"filters\":{\"types\":[\"poi\",\"address\",\"street\",\"intersection\",\"area\"]}"
        return ServiceRequest(
            "$PLACES/suggest", headers(key, "results", session, lang),
            "{\"query\":${Json.quote(query)},\"maxResults\":8,$types$near}",
        )
    }

    fun parseSuggest(json: String): List<Suggestion> = Json.parse(json)["results"].list.mapNotNull { r ->
        val path = r["more"]["pathParameters"]
        val id = path["id"].text.ifEmpty { r["id"].text }
        val type = path["type"].text.ifEmpty {
            when (r["type"].text) {
                "poi" -> "pois"
                "address" -> "addresses"
                "street" -> "streets"
                "intersection" -> "intersections"
                "area" -> "areas"
                else -> ""
            }
        }
        val title = r["title"].text
        if (id.isEmpty() || type.isEmpty() || title.isEmpty()) return@mapNotNull null
        Suggestion(title, r["subtitles"].list.joinToString(", ") { it.text }, r["distanceInMeters"].number, null, "$type/$id")
    }

    fun details(key: String, ref: String, session: String, lang: String): ServiceRequest {
        val (type, id) = ref.split("/", limit = 2)
        // Only these have an entrance, and asking for something unknown is an error.
        val wanted = if (type == "pois" || type == "addresses") "position,accessPoints" else "position"
        return ServiceRequest("$PLACES/details/${enc(type)}/${enc(id)}", headers(key, wanted, session, lang))
    }

    /** The point to drive to: the entrance if the service knows one, otherwise the middle of the place. */
    fun parseDetails(json: String, of: Suggestion): Place? {
        val r = Json.parse(json)
        val doors = r["accessPoints"].list
        val door = doors.firstOrNull { it["preferredRouting"].isTrue } ?: doors.firstOrNull()
        val at = door?.get("position")?.get("coordinates")?.takeIf { it.exists } ?: r["position"]["coordinates"]
        val lon = at[0].number ?: return null
        val lat = at[1].number ?: return null
        return Place(of.title, of.detail, lat, lon)
    }

    fun reverse(key: String, lat: Double, lon: Double, lang: String): ServiceRequest = ServiceRequest(
        "https://api.tomtom.com/search/2/reverseGeocode/${c(lat)},${c(lon)}.json?key=${enc(key)}&language=${enc(lang)}",
    )

    fun parseReverse(json: String): String = Json.parse(json)["addresses"][0]["address"]["freeformAddress"].text

    /** [stops] in driving order, the destination last. */
    fun route(key: String, from: Origin, stops: List<Place>): ServiceRequest {
        val sb = StringBuilder("https://api.tomtom.com/routing/1/calculateRoute/")
        sb.append("${c(from.lat)},${c(from.lon)}")
        for (p in stops) sb.append(":${c(p.lat)},${c(p.lon)}")
        sb.append("/json")
        sb.append("?key=${enc(key)}&instructionsType=coded&traffic=true&travelMode=car&routeType=fastest")
        from.headingDeg?.let { sb.append("&vehicleHeading=${heading(it)}") }
        return ServiceRequest(sb.toString())
    }

    fun parseRoute(json: String, stops: List<Place>): NavRoute? {
        val r = Json.parse(json)["routes"][0]
        val lat = ArrayList<Double>()
        val lon = ArrayList<Double>()
        val ends = ArrayList<Int>()
        for (leg in r["legs"].list) {
            for (p in leg["points"].list) {
                lat.add(p["latitude"].number ?: continue)
                lon.add(p["longitude"].number ?: continue)
            }
            ends.add(lat.size - 1)
        }
        // One leg for each stop, otherwise the route is not the one asked for.
        if (lat.size < 2 || ends.size != stops.size) return null
        val duration = r["summary"]["travelTimeInSeconds"].number ?: return null
        val a = lat.toDoubleArray()
        val o = lon.toDoubleArray()
        val cum = along(a, o)
        val steps = r["guidance"]["instructions"].list.mapNotNull { i ->
            val maneuver = maneuver(i["maneuver"].text, i["junctionType"].text) ?: return@mapNotNull null
            RouteStep(
                // By the point on the line, so that rounding along a long route does not add up.
                offsetM = i["pointIndex"].int?.let { cum.getOrNull(it) } ?: i["routeOffsetInMeters"].number ?: return@mapNotNull null,
                offsetS = i["travelTimeInSeconds"].number ?: 0.0,
                maneuver = maneuver,
                road = i["street"].text.ifEmpty { i["signpostText"].text }.ifEmpty { i["roadNumbers"][0].text },
                exit = i["roundaboutExitNumber"].text.toIntOrNull() ?: 0,
            )
        }
        return NavRoute(a, o, steps, duration, stops.last(), via(stops, ends, cum))
    }

    /** Null for things that need no word, such as following the road. */
    private fun maneuver(code: String, junction: String): Maneuver? = when (code) {
        "DEPART" -> Maneuver.DEPART
        "ARRIVE", "ARRIVE_LEFT", "ARRIVE_RIGHT" -> Maneuver.ARRIVE
        "STRAIGHT" -> if (junction == "ROUNDABOUT") Maneuver.ROUNDABOUT else Maneuver.STRAIGHT
        "KEEP_RIGHT" -> Maneuver.KEEP_RIGHT
        "KEEP_LEFT" -> Maneuver.KEEP_LEFT
        "BEAR_RIGHT" -> Maneuver.SLIGHT_RIGHT
        "BEAR_LEFT" -> Maneuver.SLIGHT_LEFT
        "TURN_RIGHT" -> Maneuver.RIGHT
        "TURN_LEFT" -> Maneuver.LEFT
        "SHARP_RIGHT" -> Maneuver.SHARP_RIGHT
        "SHARP_LEFT" -> Maneuver.SHARP_LEFT
        "MAKE_UTURN", "TRY_MAKE_UTURN" -> Maneuver.U_TURN
        "TAKE_EXIT", "MOTORWAY_EXIT_RIGHT" -> Maneuver.EXIT_RIGHT
        "MOTORWAY_EXIT_LEFT" -> Maneuver.EXIT_LEFT
        "ENTER_MOTORWAY", "ENTER_FREEWAY", "ENTER_HIGHWAY", "ENTRANCE_RAMP" -> Maneuver.MERGE
        "ROUNDABOUT_CROSS", "ROUNDABOUT_RIGHT", "ROUNDABOUT_LEFT", "ROUNDABOUT_BACK" -> Maneuver.ROUNDABOUT
        "TAKE_FERRY" -> Maneuver.FERRY
        else -> null
    }
}

/**
 * Free services built on OpenStreetMap that need no key: Photon finds places, Valhalla finds routes.
 * Both are shared by everyone, so the app asks them only when the person does something, never while
 * typing, and at most once a second.
 */
object OpenServices {
    /** Asked for by the people who run the route server, so that they can tell apps apart. */
    const val CLIENT_ID = "byd-trip-tracker"

    fun search(query: String, lat: Double?, lon: Double?): ServiceRequest {
        val near = if (lat != null && lon != null) "&lat=${c(lat)}&lon=${c(lon)}" else ""
        return ServiceRequest("https://photon.komoot.io/api?q=${enc(query)}&limit=8$near")
    }

    fun parseSearch(json: String, lat: Double?, lon: Double?): List<Suggestion> =
        Json.parse(json)["features"].list.mapNotNull { f ->
            val at = f["geometry"]["coordinates"]
            val pLon = at[0].number ?: return@mapNotNull null
            val pLat = at[1].number ?: return@mapNotNull null
            val (title, detail) = names(f["properties"])
            if (title.isEmpty()) return@mapNotNull null
            val d = if (lat != null && lon != null) Geo.distanceM(lat, lon, pLat, pLon) else null
            Suggestion(title, detail, d, Place(title, detail, pLat, pLon))
        }

    fun reverse(lat: Double, lon: Double): ServiceRequest =
        ServiceRequest("https://photon.komoot.io/reverse?lat=${c(lat)}&lon=${c(lon)}")

    fun parseReverse(json: String): String {
        val f = Json.parse(json)["features"][0]
        if (!f.exists) return ""
        val (title, detail) = names(f["properties"])
        return listOf(title, detail).filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun names(p: Json): Pair<String, String> {
        val street = listOf(p["street"].text, p["housenumber"].text).filter { it.isNotEmpty() }.joinToString(" ")
        val title = p["name"].text.ifEmpty { street }
        val detail = listOf(street, p["district"].text, p["city"].text, p["county"].text, p["state"].text)
            .filter { it.isNotEmpty() && it != title }.distinct().joinToString(", ")
        return title to detail
    }

    fun route(from: Origin, stops: List<Place>): ServiceRequest {
        val head = from.headingDeg?.let { ",\"heading\":${heading(it)}" } ?: ""
        val to = stops.joinToString("") { ",{\"lat\":${c(it.lat)},\"lon\":${c(it.lon)}}" }
        val body = "{\"locations\":[{\"lat\":${c(from.lat)},\"lon\":${c(from.lon)}$head}$to]," +
            "\"costing\":\"auto\",\"units\":\"kilometers\"}"
        return ServiceRequest("https://valhalla1.openstreetmap.de/route", mapOf("X-Client-Id" to CLIENT_ID), body)
    }

    fun parseRoute(json: String, stops: List<Place>): NavRoute? {
        val trip = Json.parse(json)["trip"]
        val legs = trip["legs"].list
        if (legs.isEmpty() || legs.size != stops.size) return null
        val lines = legs.map { Polyline.decode(it["shape"].text, 6) }
        val lat = lines.flatMap { it.first.asList() }.toDoubleArray()
        val lon = lines.flatMap { it.second.asList() }.toDoubleArray()
        if (lat.size < 2) return null
        val duration = trip["summary"]["time"].number ?: return null
        val cum = along(lat, lon)
        val steps = ArrayList<RouteStep>()
        val ends = ArrayList<Int>()
        var s = 0.0
        var first = 0
        for ((n, leg) in legs.withIndex()) {
            for (m in leg["maneuvers"].list) {
                val at = s
                s += m["time"].number ?: 0.0
                val maneuver = maneuver(m["type"].int ?: 0) ?: continue
                // Arriving at a stop and leaving it again is told by the stop itself.
                if (maneuver == Maneuver.ARRIVE && n < legs.size - 1 || maneuver == Maneuver.DEPART && n > 0) continue
                val sign = m["sign"]
                val road = sequenceOf(
                    m["begin_street_names"][0], m["street_names"][0],
                    sign["exit_toward_elements"][0]["text"], sign["exit_branch_elements"][0]["text"],
                ).map { it.text }.firstOrNull { it.isNotEmpty() } ?: ""
                steps.add(
                    RouteStep(
                        cum.getOrNull(first + (m["begin_shape_index"].int ?: continue)) ?: continue,
                        at, maneuver, road, m["roundabout_exit_count"].int ?: 0,
                    ),
                )
            }
            first += lines[n].first.size
            ends.add((first - 1).coerceAtLeast(0))
        }
        return NavRoute(lat, lon, steps, duration, stops.last(), via(stops, ends, cum))
    }

    /** Valhalla's maneuver numbers. Null for a change of road name, and for leaving a roundabout. */
    private fun maneuver(type: Int): Maneuver? = when (type) {
        1, 2, 3 -> Maneuver.DEPART
        4, 5, 6 -> Maneuver.ARRIVE
        9 -> Maneuver.SLIGHT_RIGHT
        10 -> Maneuver.RIGHT
        11 -> Maneuver.SHARP_RIGHT
        12, 13 -> Maneuver.U_TURN
        14 -> Maneuver.SHARP_LEFT
        15 -> Maneuver.LEFT
        16 -> Maneuver.SLIGHT_LEFT
        18, 23 -> Maneuver.KEEP_RIGHT
        19, 24 -> Maneuver.KEEP_LEFT
        20 -> Maneuver.EXIT_RIGHT
        21 -> Maneuver.EXIT_LEFT
        17, 22 -> Maneuver.STRAIGHT
        25, 37, 38 -> Maneuver.MERGE
        26 -> Maneuver.ROUNDABOUT
        28 -> Maneuver.FERRY
        else -> null
    }
}

private fun via(stops: List<Place>, ends: List<Int>, cum: DoubleArray): List<RouteStop> =
    stops.dropLast(1).mapIndexed { i, p -> RouteStop(p, cum[ends[i]]) }

private fun along(lat: DoubleArray, lon: DoubleArray): DoubleArray {
    val cum = DoubleArray(lat.size)
    for (i in 1 until lat.size) cum[i] = cum[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i])
    return cum
}
