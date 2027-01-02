// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

/** A route as text, to carry on with it after the app was closed and without the internet. */
object RouteText {
    /** [stops] is what the route was asked for, the destination last. */
    class Kept(val route: NavRoute, val stops: List<Place>, val savedMs: Long)

    fun write(k: Kept): String {
        val r = k.route
        return "{\"at\":${k.savedMs},\"s\":${r.durationS},\"stops\":[${k.stops.joinToString(",") { place(it) }}]," +
            "\"lat\":[${r.lat.joinToString(",")}],\"lon\":[${r.lon.joinToString(",")}]," +
            "\"via\":[${r.via.joinToString(",") { "{\"m\":${it.offsetM},\"p\":${place(it.place)}}" }}]," +
            // The route adds the steps for its stops by itself.
            "\"steps\":[${r.steps.filter { it.maneuver != Maneuver.WAYPOINT }.joinToString(",") {
                "{\"m\":${it.offsetM},\"s\":${it.offsetS},\"k\":\"${it.maneuver.name}\",\"r\":${Json.quote(it.road)},\"e\":${it.exit}}"
            }}]}"
    }

    /** Null when the text is damaged. */
    fun read(text: String): Kept? = try {
        val j = Json.parse(text)
        val stops = j["stops"].list.map { place(it)!! }
        val route = NavRoute(
            j["lat"].list.map { it.number!! }.toDoubleArray(),
            j["lon"].list.map { it.number!! }.toDoubleArray(),
            j["steps"].list.map { s ->
                RouteStep(s["m"].number!!, s["s"].number!!, Maneuver.valueOf(s["k"].text), s["r"].text, s["e"].number?.toInt() ?: 0)
            },
            j["s"].number!!,
            stops.last(),
            j["via"].list.map { RouteStop(place(it["p"])!!, it["m"].number!!) },
        )
        Kept(route, stops, j["at"].number!!.toLong())
    } catch (_: RuntimeException) {
        null
    }

    private fun place(p: Place) = "{\"n\":${Json.quote(p.name)},\"d\":${Json.quote(p.detail)},\"la\":${p.lat},\"lo\":${p.lon}}"

    private fun place(j: Json): Place? {
        return Place(j["n"].text, j["d"].text, j["la"].number ?: return null, j["lo"].number ?: return null)
    }
}
