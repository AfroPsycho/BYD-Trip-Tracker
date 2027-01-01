// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.offline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.Suggestion
import io.github.afropsycho.bydtriptracker.core.offline.SearchText
import kotlin.math.ln

/** Finds places and streets in the database that was downloaded. */
object OfflineSearch {
    private var db: SQLiteDatabase? = null

    fun isReady(context: Context): Boolean = PackStore.search(context).exists()

    /** Takes a moment; not for the main thread. */
    @Synchronized
    fun find(context: Context, query: String, lat: Double?, lon: Double?): List<Suggestion> {
        val match = SearchText.match(query) ?: return emptyList()
        val words = SearchText.plain(query)
        return try {
            val open = db ?: SQLiteDatabase.openDatabase(PackStore.search(context).path, null, SQLiteDatabase.OPEN_READONLY).also { db = it }
            val found = ArrayList<Pair<Double, Suggestion>>()
            open.rawQuery(
                "SELECT p.id, p.name, p.area, p.rank, p.lat, p.lon FROM places p WHERE p.id IN " +
                    "(SELECT docid FROM words WHERE text MATCH ? LIMIT 20000)",
                arrayOf(match),
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    val la = c.getDouble(4)
                    val lo = c.getDouble(5)
                    val away = if (lat != null && lon != null) Geo.distanceM(lat, lon, la, lo) else null
                    val plain = SearchText.plain(name)
                    val fits = when {
                        plain == words -> 6.0
                        plain.startsWith(words) -> 3.0
                        words.substringBefore(' ') in plain -> 1.0
                        else -> 0.0
                    }
                    // Ten times as far costs as much as two steps of importance.
                    val score = c.getInt(3) + fits - if (away == null) 0.0 else ln(1 + away / 1000) * 0.87
                    found.add(score to Suggestion(name, c.getString(2), away, Place(name, c.getString(2), la, lo)))
                }
            }
            found.sortedByDescending { it.first }.map { it.second }.distinctBy { it.title to it.detail }.take(12)
        } catch (_: Exception) {
            // Broken or just replaced: the next search opens it again.
            closeDb()
            emptyList()
        }
    }

    /** Before the database is replaced or removed. */
    @Synchronized
    fun close() = closeDb()

    private fun closeDb() {
        db?.close()
        db = null
    }
}
