// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.nav

import java.net.URLDecoder
import java.util.Base64
import java.util.Locale
import kotlin.math.abs

/** The places of a link. [fromStart]: the first one is where the shared route began. */
data class LinkStops(val stops: List<SentStop>, val fromStart: Boolean)

/**
 * Finds places in Google Maps links and written coordinates, the same way the Telegram bot does
 * (bot/src/links.js). Google does not document its links, so what is not found is left out.
 */
object MapsLink {
    private const val NUM = "-?\\d{1,3}(?:\\.\\d+)?"
    private val pair = Regex("^\\s*(?:loc:)?\\s*($NUM)\\s*,\\s*($NUM)\\s*(?:\\((.*)\\))?\\s*$")
    private val degrees = Regex(
        "(\\d+)°\\s*(\\d+)['’′]\\s*([\\d.]+)[\"”″]\\s*([NS])[\\s,+]+(\\d+)°\\s*(\\d+)['’′]\\s*([\\d.]+)[\"”″]\\s*([EW])",
        RegexOption.IGNORE_CASE,
    )
    private val link = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)
    private val bare = Regex("(?<![/\\w.])(?:maps\\.app\\.goo\\.gl|(?:www\\.|maps\\.)?google\\.[a-z.]{2,6})/[^\\s<>\"]+", RegexOption.IGNORE_CASE)
    private val written = Regex("^\\s*(-?\\d{1,2}[.,]\\d{2,})\\s*[,;\\s]\\s*(-?\\d{1,3}[.,]\\d{2,})\\s*$")
    private val mine = Regex(
        "(?iu)^(konumum|(mevcut|şu anki|geçerli) konum(um)?|(my|your|current) location|my position)$",
    )
    private val hosts = Regex("^(maps\\.app\\.goo\\.gl|goo\\.gl|(([a-z0-9-]+\\.)*)google\\.(com|[a-z]{2}|com?\\.[a-z]{2}))$", RegexOption.IGNORE_CASE)

    /** The link in what was typed or pasted, or null. */
    fun find(text: String): String? {
        val m = link.find(text)?.value ?: bare.find(text)?.value?.let { "https://$it" } ?: return null
        return m.trimEnd(')', ',', '.', ';')
    }

    /** "41.0082, 28.9784", also with commas as decimal marks. */
    fun coordinates(text: String): SentStop? {
        val m = written.find(text) ?: return null
        return at(m.groupValues[1].replace(',', '.'), m.groupValues[2].replace(',', '.'), null)
    }

    private fun at(lat: String, lon: String, name: String?): SentStop? {
        val la = lat.toDoubleOrNull() ?: return null
        val lo = lon.toDoubleOrNull() ?: return null
        if (abs(la) > 90 || abs(lo) > 180 || la == 0.0 && lo == 0.0) return null
        return SentStop(if (name.isNullOrBlank()) String.format(Locale.ROOT, "%.5f, %.5f", la, lo) else name, la, lo)
    }

    private fun fromText(text: String?): SentStop? {
        val t = (text ?: "").trim()
        if (t.isEmpty()) return null
        pair.find(t)?.let { return at(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        degrees.find(t)?.let { d ->
            val g = d.groupValues
            fun deg(a: String, b: String, c: String, s: String): Double {
                val v = a.toDouble() + b.toDouble() / 60 + (c.toDoubleOrNull() ?: 0.0) / 3600
                return if (s.uppercase(Locale.ROOT) in "SW") -v else v
            }
            return at(deg(g[1], g[2], g[3], g[4]).toString(), deg(g[5], g[6], g[7], g[8]).toString(), null)
        }
        return SentStop(t.take(120), null, null)
    }

    private fun named(p: SentStop, point: SentStop?): SentStop = if (p.lat != null || point == null) p else point.copy(name = p.name)

    private fun isMine(name: String) = mine.matches(name.trim())

    /** One piece of the "geocode" parameter: a small protobuf with latitude and longitude as whole millionths. */
    fun decodeGeocode(piece: String): SentStop? {
        if (piece.isEmpty()) return null
        val b = try {
            Base64.getUrlDecoder().decode(piece.replace('+', '-').replace('/', '_').trimEnd('='))
        } catch (_: IllegalArgumentException) {
            return null
        }
        var i = 0
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (i < b.size && shift < 63) {
                val x = b[i++].toInt()
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) break
                shift += 7
            }
            return v
        }
        var lat: Int? = null
        var lon: Int? = null
        while (i < b.size) {
            val tag = varint()
            when ((tag and 7).toInt()) {
                5 -> {
                    if (i + 4 > b.size) break
                    val v = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or ((b[i + 2].toInt() and 0xFF) shl 16) or (b[i + 3].toInt() shl 24)
                    if (tag shr 3 == 2L) lat = v
                    if (tag shr 3 == 3L) lon = v
                    i += 4
                }
                1 -> i += 8
                2 -> {
                    val n = varint()
                    if (n < 0 || n > b.size) break
                    i += n.toInt()
                }
                0 -> varint()
                else -> break
            }
        }
        return at(((lat ?: return null) / 1e6).toString(), ((lon ?: return null) / 1e6).toString(), null)
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: IllegalArgumentException) {
        s
    }

    private class Address(val host: String, val path: String, val query: Map<String, String>)

    private fun address(url: String): Address? {
        val m = Regex("^https?://([^/?#]+)([^?#]*)(?:\\?([^#]*))?", RegexOption.IGNORE_CASE).find(url) ?: return null
        val q = HashMap<String, String>()
        for (p in m.groupValues[3].split('&')) {
            if (p.isEmpty()) continue
            val k = decode(p.substringBefore('='))
            if (k !in q) q[k] = decode(p.substringAfter('=', ""))
        }
        return Address(m.groupValues[1].substringAfterLast('@').substringBefore(':').lowercase(Locale.ROOT), m.groupValues[2], q)
    }

    /** What a full Google Maps address says, or null when it says nothing. */
    fun parse(url: String): LinkStops? {
        val u = address(url) ?: return null
        val q = u.query
        fun route(points: List<SentStop?>): LinkStops? {
            // points: [start, stop, stop, ...]; a start that is empty or "my position" is no stop.
            val start = points.firstOrNull()?.takeIf { !isMine(it.name) }
            val stops = listOfNotNull(start) + points.drop(1).filterNotNull().filter { !isMine(it.name) }
            return if (stops.isEmpty()) null else LinkStops(stops, start != null && stops.size > 1)
        }
        q["daddr"]?.takeIf { it.isNotEmpty() }?.let { to ->
            val codes = (q["geocode"] ?: "").split(';')
            val texts = listOf(q["saddr"] ?: "") + to.split(Regex("\\s+to:\\s*"))
            return route(texts.mapIndexed { i, t -> fromText(t)?.let { p -> named(p, codes.getOrNull(i)?.let { decodeGeocode(it) }) } })
        }
        q["destination"]?.takeIf { it.isNotEmpty() }?.let { to ->
            val via = (q["waypoints"] ?: "").split('|').filter { it.isNotEmpty() }
            return route((listOf(q["origin"] ?: "") + via + to).map { fromText(it) })
        }
        val path = u.path
        val plain = decode(path)
        Regex("/maps/dir/(.*)$").find(path)?.let { dir ->
            val parts = ArrayList<String>()
            for (s in dir.groupValues[1].split('/')) {
                if (s.startsWith("@") || s.startsWith("data=") || s.startsWith("am=")) break
                parts.add(decode(s))
            }
            while (parts.size > 1 && parts.last().isBlank()) parts.removeAt(parts.size - 1)
            val points = parts.map { fromText(it) }
            // The points of the places with a name, in the same order as in the path.
            val inData = Regex("!2m2!1d(-?[\\d.]+)!2d(-?[\\d.]+)").findAll(plain).map { at(it.groupValues[2], it.groupValues[1], null) }.toList()
            val open = points.count { it != null && it.lat == null }
            var k = 0
            return route(
                when (inData.size) {
                    open -> points.map { p -> if (p != null && p.lat == null) named(p, inData[k++]) else p }
                    points.count { it != null } -> points.map { p -> p?.let { named(it, inData[k++]) } }
                    else -> points
                },
            )
        }
        val pin = Regex("!3d(-?[\\d.]+)!4d(-?[\\d.]+)").findAll(plain).lastOrNull()?.let { at(it.groupValues[1], it.groupValues[2], null) }
        val place = Regex("/maps/(?:place|search)/([^/@][^/]*)").find(path)
        fromText(place?.let { decode(it.groupValues[1]) } ?: q["q"] ?: q["query"])?.let { return LinkStops(listOf(named(it, pin)), false) }
        val eye = Regex("@(-?[\\d.]+),(-?[\\d.]+)").find(path)?.let { at(it.groupValues[1], it.groupValues[2], null) }
        val ll = pair.find(q["ll"] ?: "")?.let { at(it.groupValues[1], it.groupValues[2], null) }
        return (pin ?: eye ?: ll)?.let { LinkStops(listOf(it), false) }
    }

    /**
     * Opens a link as far as needed to know its places. [next] asks an address where it leads, without
     * following it, and answers null when it leads nowhere else. Only Google's own addresses are asked.
     */
    fun resolve(start: String, next: (String) -> String?): LinkStops? {
        var url = start
        var best: LinkStops? = null
        for (hop in 0 until 6) {
            val u = address(url) ?: break
            if (!hosts.matches(u.host)) break
            val on = u.query["continue"]
            if (u.host.startsWith("consent.") && !on.isNullOrEmpty()) {
                url = on
                continue
            }
            parse(url)?.let { best = it }
            if (best?.stops?.all { it.lat != null } == true) break
            val to = next(url) ?: break
            url = if (to.startsWith("/")) Regex("^https?://[^/]+").find(url)!!.value + to else to
        }
        return best
    }
}
