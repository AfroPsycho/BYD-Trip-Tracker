// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.offline

import io.github.afropsycho.bydtriptracker.core.MapBox
import io.github.afropsycho.bydtriptracker.core.nav.Json
import java.text.Normalizer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/** One file that can be downloaded. */
data class PackFile(val name: String, val bytes: Long, val sha256: String, val date: String)

data class Province(val id: String, val name: String, val box: MapBox?) {
    val file: String get() = "map-$id.pmtiles"
}

/** What the project offers for use without internet. */
class PackIndex(val files: Map<String, PackFile>, val provinces: List<Province>) {
    companion object {
        const val ALL_MAP = "map-tr.pmtiles"
        const val SEARCH = "search-tr.db.gz"
        const val ROUTE = "route-tr.tar"

        fun parse(json: String): PackIndex {
            val j = Json.parse(json)
            val files = HashMap<String, PackFile>()
            for (name in j["files"].keys) {
                val f = j["files"][name]
                val bytes = f["bytes"].number?.toLong() ?: continue
                val sha = f["sha256"].text
                if (sha.length == 64 && safe(name)) files[name] = PackFile(name, bytes, sha.lowercase(Locale.ROOT), f["date"].text)
            }
            val provinces = j["provinces"].list.mapNotNull { p ->
                val id = p["id"].text
                if (!Regex("\\d\\d").matches(id)) return@mapNotNull null
                val b = p["bbox"].list.mapNotNull { it.number }
                Province(id, p["name"].text, if (b.size == 4) MapBox(b[1], b[0], b[3], b[2]) else null)
            }
            return PackIndex(files, provinces)
        }

        /** Names become file names on the device, so nothing else gets through. */
        private fun safe(name: String) = Regex("[a-z0-9][a-z0-9.-]{1,60}").matches(name) && !name.contains("..")
    }
}

/** Words the way the search database has them: small letters without dots and hooks. */
object SearchText {
    private val turkish = mapOf('ı' to 'i', 'İ' to 'i', 'I' to 'i')

    fun plain(s: String): String {
        val small = buildString { for (c in s) append(turkish[c] ?: c) }.lowercase(Locale.ROOT)
        val bare = Normalizer.normalize(small, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return bare.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    /** A query for the full text table: every word must be there, or a word that begins with it. Null for nothing to ask. */
    fun match(query: String): String? =
        plain(query).split(' ').filter { it.isNotEmpty() }.take(8).takeIf { it.isNotEmpty() }?.joinToString(" ") { "$it*" }
}

/** The tiles that cover an area. */
object Tiles {
    fun x(lon: Double, z: Int): Int = floor((lon + 180) / 360 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

    fun y(lat: Double, z: Int): Int =
        floor((1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.05, 85.05)))) / PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

    /** All tiles of [box] from zoom 0 to [deepest], the coarse ones first. */
    fun cover(box: MapBox, deepest: Int): List<Triple<Int, Int, Int>> {
        val out = ArrayList<Triple<Int, Int, Int>>()
        for (z in 0..deepest) {
            for (x in x(box.west, z)..x(box.east, z)) for (y in y(box.north, z)..y(box.south, z)) out.add(Triple(z, x, y))
        }
        return out
    }

    fun count(box: MapBox, deepest: Int): Int = (0..deepest).sumOf { z ->
        (x(box.east, z) - x(box.west, z) + 1).coerceAtMost(100_000) * (y(box.south, z) - y(box.north, z) + 1).coerceAtMost(20_000)
    }

    /** The deepest zoom at which [box] stays within [most] tiles, or null when it is too wide to be of use. */
    fun depthFor(box: MapBox, most: Int, least: Int = 11): Int? = (14 downTo least).firstOrNull { count(box, it) <= most }
}
