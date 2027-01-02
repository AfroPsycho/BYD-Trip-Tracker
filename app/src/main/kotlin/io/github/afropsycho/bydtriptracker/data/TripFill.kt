// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import android.content.Context
import io.github.afropsycho.bydtriptracker.core.DriveStyle
import io.github.afropsycho.bydtriptracker.core.maps.Corridor
import io.github.afropsycho.bydtriptracker.core.maps.RoadNames
import io.github.afropsycho.bydtriptracker.maps.MapFiles
import io.github.afropsycho.bydtriptracker.maps.Streets
import io.github.afropsycho.bydtriptracker.ui.isOnline
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Works out once for every finished drive what the lists show about it: how it was driven, the streets it began
 * and ended in, and whether sentry was on afterwards. What is missing because there was no internet is tried
 * again after the next drive.
 */
object TripFill {
    /** Map tiles to load at most at one time. Trips of one week mostly share a handful. */
    private const val MOST_TILES = 12
    private const val JUST_MS = 10 * 60_000L
    private val one = Mutex()

    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        one.withLock {
            val app = context.applicationContext
            val dao = AppDatabase.get(app).tripDao()
            val streets = Streets(app)
            var left = if (isOnline(app)) MOST_TILES else 0
            fun street(lat: Double, lon: Double): String? {
                val t = Corridor.at(RoadNames.ZOOM, lat, lon)
                if (!MapFiles.hasRoads(app, t.x, t.y)) {
                    if (left <= 0) return null
                    left--
                    if (!MapFiles.fetchRoads(app, t.x, t.y)) return null
                }
                // Nothing with a name nearby: remembered as such.
                return streets.at(lat, lon, null, null, 80.0) ?: ""
            }
            for (s in dao.unfilled(System.currentTimeMillis() - JUST_MS)) {
                if (s.brakes == null) {
                    val f = dao.samplesOf(s.id)
                    val d = DriveStyle.of(LongArray(f.size) { f[it].tMs }, DoubleArray(f.size) { f[it].speedKmh })
                    dao.setStyle(s.id, d.brakes, d.launches)
                }
                if (s.startPlace == null) street(s.startLat, s.startLon)?.let { dao.setStartPlace(s.id, it) }
                if (s.endPlace == null) street(s.endLat, s.endLon)?.let { dao.setEndPlace(s.id, it) }
                if (s.sentry == null && System.currentTimeMillis() - s.endMs in 0..JUST_MS) {
                    dao.setSentry(s.id, EngineControl.files(app)?.readConfig()?.sentry == true)
                }
            }
        }
    }
}
