// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.nav.Json

/** How long a new route took after leaving the old one. Holds times only, never a position. */
class RerouteLog(context: Context) {
    private val sp = (context.applicationContext ?: context).getSharedPreferences("reroutes", Context.MODE_PRIVATE)

    data class Entry(
        val atMs: Long,
        /** From the first position off the route until it was taken as leaving it. */
        val noticedMs: Long,
        /** From then until the new route was there. */
        val answeredMs: Long,
        val requests: Int,
        val tomTom: Boolean,
    )

    val entries: List<Entry>
        get() = try {
            Json.parse(sp.getString("list", null) ?: "[]").list.map {
                Entry(
                    it[0].number?.toLong() ?: 0, it[1].number?.toLong() ?: 0, it[2].number?.toLong() ?: 0,
                    it[3].int ?: 0, it[4].int == 1,
                )
            }
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    fun add(e: Entry) {
        val s = (listOf(e) + entries).take(MAX).joinToString(",", "[", "]") {
            "[${it.atMs},${it.noticedMs},${it.answeredMs},${it.requests},${if (it.tomTom) 1 else 0}]"
        }
        sp.edit().putString("list", s).apply()
    }

    private companion object {
        const val MAX = 20
    }
}
