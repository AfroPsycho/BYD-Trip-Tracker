// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.offline

import android.content.Context
import com.valhalla.valhalla.ValhallaKotlin
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.OpenServices
import io.github.afropsycho.bydtriptracker.core.nav.Origin
import io.github.afropsycho.bydtriptracker.core.nav.Place
import org.json.JSONObject
import java.io.File

/** Finds routes on the device itself, with the road data that was downloaded. One request at a time. */
object OfflineRouter {
    private var engine: ValhallaKotlin? = null
    private var handle = 0L
    private var opened = ""

    /** Why the last try did not work, for the diagnostics page. */
    @Volatile
    var lastError: String = ""
        private set

    fun isReady(context: Context): Boolean = PackStore.route(context).exists()

    /** Takes a moment; not for the main thread. Null when there is no way, or no road data. */
    @Synchronized
    fun route(context: Context, from: Origin, stops: List<Place>): NavRoute? {
        val data = PackStore.route(context)
        if (!data.exists()) return null
        return try {
            open(context, data)
            val e = engine ?: return null
            val request = OpenServices.route(from, stops).body ?: return null
            val answer = String(e.route(handle, request.toByteArray()), Charsets.UTF_8)
            val route = OpenServices.parseRoute(answer, stops)
            lastError = if (route == null) answer.take(200) else ""
            route
        } catch (e: Throwable) {
            // Also when the native library does not load on this device.
            lastError = e.toString().take(200)
            null
        }
    }

    private fun open(context: Context, data: File) {
        val key = data.path + data.lastModified()
        if (handle != 0L && opened == key) return
        close()
        val config = JSONObject(context.assets.open("valhalla.json").bufferedReader().use { it.readText() })
        config.getJSONObject("mjolnir").apply {
            put("tile_extract", data.path)
            put("tile_dir", "")
            put("traffic_extract", "")
            put("admin", "")
            put("landmarks", "")
            put("timezone", "")
            put("transit_dir", "")
            put("transit_feeds_dir", "")
            // The head unit has little memory to spare.
            put("max_cache_size", 100_000_000)
        }
        val file = File(context.noBackupFilesDir, "valhalla.json")
        file.writeText(config.toString())
        val e = ValhallaKotlin()
        engine = e
        handle = e.createActor(file.path, null)
        if (handle == 0L) throw IllegalStateException("the route engine did not start")
        opened = key
    }

    /** Before the road data is replaced or removed. */
    @Synchronized
    fun close() {
        if (handle != 0L) engine?.deleteActor(handle)
        handle = 0
        opened = ""
    }
}
