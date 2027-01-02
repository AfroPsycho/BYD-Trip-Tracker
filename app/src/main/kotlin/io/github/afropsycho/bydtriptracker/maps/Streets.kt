// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.maps

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.Timeline
import io.github.afropsycho.bydtriptracker.core.maps.Corridor
import io.github.afropsycho.bydtriptracker.core.maps.RoadNames
import io.github.afropsycho.bydtriptracker.core.maps.RoadTile
import io.github.afropsycho.bydtriptracker.core.maps.TileId
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.recorder.LiveState
import io.github.afropsycho.bydtriptracker.video.EngineControl
import io.github.afropsycho.bydtriptracker.video.PlaceNote
import java.util.concurrent.atomic.AtomicBoolean

/** Names of roads, only from map data that is on the device already. Nothing here uses the internet. */
class Streets(context: Context) {
    private val app = context.applicationContext ?: context
    private val tiles = object : LinkedHashMap<Long, RoadTile?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, RoadTile?>?): Boolean = size > 24
    }
    private val names = RoadNames { x, y ->
        val key = x.toLong() shl 32 or y.toLong()
        // A missing one can turn up any moment, when the map loads it.
        tiles[key] ?: MapFiles.roads(app, x, y)?.also { tiles[key] = it }
    }

    fun at(lat: Double, lon: Double, headingDeg: Double?, before: String?, withinM: Double = 30.0): String? = names.at(lat, lon, headingDeg, before, withinM)

    /** One name, or null, for every sample of the trip. Takes a moment; call it off the main thread. */
    fun along(t: Timeline): Array<String?> {
        val out = arrayOfNulls<String>(t.size)
        var last = -1
        for (i in 0 until t.size) {
            if (last >= 0 && Geo.distanceM(t.lat[last], t.lon[last], t.lat[i], t.lon[i]) < 8) {
                out[i] = out[i - 1]
                continue
            }
            out[i] = names.at(t.lat[i], t.lon[i], t.headingDeg[i], out.getOrNull(i - 1))
            last = i
        }
        return out
    }

    companion object {
        /** About what one tile takes on the line, packed. In the middle of a city more, in the country less. */
        private const val TILE_MB = 0.1

        fun megabytes(tiles: Int): Int = Math.ceil(tiles * TILE_MB).toInt().coerceAtLeast(1)

        /** The parts of the trip whose roads are not on the device yet. */
        fun missing(context: Context, t: Timeline): List<TileId> {
            val all = LinkedHashSet<TileId>()
            for (i in 0 until t.size) all.add(Corridor.at(RoadNames.ZOOM, t.lat[i], t.lon[i]))
            return all.filter { !MapFiles.hasRoads(context, it.x, it.y) }
        }
    }
}

/**
 * Writes down for the video engine where the car is, because the engine has no location of its own, and while the
 * car is off the app does not run. The last note is where the car was parked.
 */
object PlaceWriter {
    private var streets: Streets? = null
    private var last: PlaceNote? = null
    private var lastUp = 0L
    private val busy = AtomicBoolean(false)

    /** Off the main thread, as often as you like. */
    fun tick(context: Context, live: LiveState) {
        val lat = live.lat ?: return
        val lon = live.lon ?: return
        val up = SystemClock.elapsedRealtime()
        if (up - lastUp < 2_000 || live.lastFixUptimeMs == 0L || SystemClock.uptimeMillis() - live.lastFixUptimeMs > 5_000) return
        if (!busy.compareAndSet(false, true)) return
        try {
            lastUp = up
            val l = last
            // Standing still: now and then, so that the note stays young and a late name still gets in.
            if (l != null && up - l.atUp < 30_000 && Geo.distanceM(l.lat, l.lon, lat, lon) < 10) return
            if (!BotLink.isPaired(context)) return
            val files = EngineControl.files(context)?.takeIf { it.readConfig().wanted } ?: return
            val s = streets ?: Streets(context).also { streets = it }
            val n = PlaceNote(lat, lon, s.at(lat, lon, live.headingDeg, l?.street, 60.0) ?: "", up, EngineControl.boot(context))
            files.writePlace(n)
            last = n
        } finally {
            busy.set(false)
        }
    }
}
