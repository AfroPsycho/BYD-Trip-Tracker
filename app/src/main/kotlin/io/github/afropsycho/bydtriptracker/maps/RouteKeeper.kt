// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.maps

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.maps.Corridor
import io.github.afropsycho.bydtriptracker.core.maps.KeepRule
import io.github.afropsycho.bydtriptracker.core.maps.TileId
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.RouteText
import io.github.afropsycho.bydtriptracker.ui.MapLook
import io.github.afropsycho.bydtriptracker.ui.isNight
import io.github.afropsycho.bydtriptracker.ui.isOnline
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Keeps the route in use and the narrow strip of map along it on the device, so that guidance goes on when the
 * internet goes away on the road. Everything is deleted a day after it was saved, or when guidance that runs
 * longer ends.
 */
object RouteKeeper {
    private const val MOST_TILES = 1_500
    private const val MOST_BYTES = 80_000_000L
    private const val AGAIN_MS = 15_000L

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "route-keeper").apply { isDaemon = true } }

    @Volatile
    private var guiding = false

    /** The tiles of the route in use. */
    @Volatile
    private var wanted: Set<TileId> = emptySet()

    /** Changes with every route, so that the work for the one before ends. */
    @Volatile
    private var turn = 0

    private fun dir(c: Context) = File(c.filesDir, "route-map")
    private fun routeFile(c: Context) = File(dir(c), "route.json")
    private fun file(c: Context, t: TileId) = File(dir(c), "${t.z}-${t.x}-${t.y}")

    /** A new route is in use. */
    @Synchronized
    fun begin(context: Context, route: NavRoute, stops: List<Place>) {
        val c = context.applicationContext
        guiding = true
        val mine = ++turn
        worker.execute {
            try {
                dir(c).mkdirs()
                val text = RouteText.write(RouteText.Kept(route, stops, System.currentTimeMillis()))
                val part = File(routeFile(c).path + ".new")
                part.writeText(text)
                part.renameTo(routeFile(c))
            } catch (_: IOException) {
            }
            val look = MapLook.of(Prefs(c), isNight(c))
            // Somebody else's map server may not want to be copied from.
            if (look.uri == null) return@execute
            val tiles = Corridor.tiles(route.lat, route.lon, MOST_TILES)
            wanted = tiles.toHashSet()
            fetch(c, look.uri, tiles, mine)
        }
    }

    /** Guidance is over. What is older than a day goes now, the rest when its day is over. */
    @Synchronized
    fun end(context: Context) {
        if (!guiding) return
        guiding = false
        turn++
        wanted = emptySet()
        purge(context)
    }

    /** At every start and now and then. */
    fun purge(context: Context) {
        val c = context.applicationContext
        worker.execute {
            val now = System.currentTimeMillis()
            dir(c).listFiles()?.forEach { if (KeepRule.over(it.lastModified(), now, guiding)) it.delete() }
        }
    }

    /** The kept route to exactly these stops, if its day is not over. */
    fun route(context: Context, stops: List<Place>): NavRoute? {
        val k = try {
            RouteText.read(routeFile(context).readText())
        } catch (_: IOException) {
            null
        } ?: return null
        return k.route.takeIf { k.stops == stops && !KeepRule.over(k.savedMs, System.currentTimeMillis(), guiding) }
    }

    fun tile(c: Context, t: TileId): ByteArray? = try {
        file(c, t).takeIf { it.exists() && !KeepRule.over(it.lastModified(), System.currentTimeMillis(), guiding) }?.readBytes()
    } catch (_: IOException) {
        null
    }

    /** Of what the map loads by itself, the part that lies along the route is not loaded a second time. */
    fun offer(c: Context, t: TileId, bytes: ByteArray) {
        if (t in wanted) save(c, t, bytes)
    }

    private fun save(c: Context, t: TileId, bytes: ByteArray) {
        val to = file(c, t)
        try {
            val part = File(to.path + "." + Thread.currentThread().id)
            part.writeBytes(bytes)
            part.renameTo(to)
        } catch (_: IOException) {
            // No room: the map then needs the internet there.
        }
    }

    private fun fetch(c: Context, style: String, tiles: List<TileId>, mine: Int) {
        var address: String? = null
        var used = 0L
        for (t in tiles) {
            if (file(c, t).exists()) continue
            while (true) {
                if (turn != mine) return
                try {
                    if (!isOnline(c)) throw IOException("no internet")
                    // The letters and symbols come with it; they are on the device already if the map was ever shown.
                    val a = address ?: MapFiles.fetchStyle(c, style)?.also { address = it } ?: throw IOException("no address")
                    // Passes through MapFiles, which hands it to [offer].
                    used += MapFiles.load(c, a.replace("{z}", "${t.z}").replace("{x}", "${t.x}").replace("{y}", "${t.y}"))
                    break
                } catch (_: IOException) {
                    SystemClock.sleep(AGAIN_MS)
                }
            }
            if (used > MOST_BYTES) return
        }
    }
}
