// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.maps

import android.content.Context
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.maps.RoadNames
import io.github.afropsycho.bydtriptracker.core.maps.RoadTile
import io.github.afropsycho.bydtriptracker.core.maps.TileId
import io.github.afropsycho.bydtriptracker.ui.MapLook
import io.github.afropsycho.bydtriptracker.ui.isOnline
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Stands between the map engine and OpenFreeMap: the strip of map kept for a route comes from the device, and so
 * do the style, letters and symbols as they last came. Everything else goes to the internet as usual.
 */
object MapFiles {
    private const val HOST = "tiles.openfreemap.org"
    private const val MOST_ROADS = 4_000
    private const val FRESH_MS = 24 * 3_600_000L
    private val TILE = Regex("/planet/[^/]+/(\\d+)/(\\d+)/(\\d+)\\.pbf")

    private var installed = false
    /** Main thread, after MapLibre has started. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        HttpRequestUtil.setOkHttpClient(client(context.applicationContext))
        // Otherwise the engine does not even ask while there is no network.
        MapLibre.setConnected(true)
    }

    fun client(app: Context): OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
        .connectTimeout(10, TimeUnit.SECONDS)
        .addInterceptor { chain -> answer(app, chain) }
        .build()

    private fun answer(app: Context, chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != HOST) return chain.proceed(request)
        val t = TILE.matchEntire(request.url.encodedPath)
        if (t != null) {
            val (z, x, y) = t.destructured
            val id = TileId(z.toInt(), x.toInt(), y.toInt())
            RouteKeeper.tile(app, id)?.let { return ok(request, it, "application/x-protobuf") }
            if (!isOnline(app)) throw IOException("no internet, and this tile is not on the device")
            val r = chain.proceed(request)
            if (r.code != 200 || request.method != "GET") return r
            val type = r.body?.contentType()
            val bytes = r.body?.bytes() ?: ByteArray(0)
            RouteKeeper.offer(app, id, bytes)
            // The road names of what the map loads anyway stay, so that they never have to be fetched for themselves.
            if (id.z == RoadNames.ZOOM) RoadTile.cut(bytes)?.let { keepRoads(app, id.x, id.y, it) }
            return r.newBuilder().removeHeader("Content-Encoding").removeHeader("Content-Length").body(bytes.toResponseBody(type)).build()
        }
        val kept = kept(app, request.url.toString())
        val online = isOnline(app)
        if (kept.exists() && (!online || System.currentTimeMillis() - kept.lastModified() < freshFor(request))) return ok(request, kept.readBytes(), typeOf(request))
        try {
            if (!online) throw IOException("no internet")
            val r = chain.proceed(request)
            if (r.code == 200 && request.method == "GET") {
                val type = r.body?.contentType()
                val bytes = r.body?.bytes() ?: ByteArray(0)
                keep(kept, bytes)
                // The body could be read only once, and it is no longer packed.
                return r.newBuilder().removeHeader("Content-Encoding").removeHeader("Content-Length").body(bytes.toResponseBody(type)).build()
            }
            if (r.code < 500 || !kept.exists()) return r
            r.close()
        } catch (e: IOException) {
            if (!kept.exists()) throw e
        }
        return ok(request, kept.readBytes(), typeOf(request))
    }

    /** The style names the newest map, so it is asked for daily. Letters and symbols hardly ever change. */
    private fun freshFor(r: Request): Long = if (r.url.encodedPath.startsWith("/fonts") || r.url.encodedPath.startsWith("/sprites")) 30 * FRESH_MS else FRESH_MS

    private fun typeOf(r: Request): String = if (r.url.encodedPath.endsWith(".png")) "image/png" else "application/octet-stream"

    private fun ok(request: Request, bytes: ByteArray, type: String): Response = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
        .body(bytes.toResponseBody(type.toMediaTypeOrNull()))
        .build()

    private fun kept(app: Context, url: String): File {
        val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(app.filesDir, "map-style"), name)
    }

    private fun keep(to: File, bytes: ByteArray) {
        try {
            to.parentFile?.mkdirs()
            val part = File(to.path + "." + Thread.currentThread().id)
            part.writeBytes(bytes)
            part.renameTo(to)
        } catch (_: IOException) {
            // No room: it just has to be asked for again.
        }
    }

    /** Whether the style can be shown without internet. */
    fun hasStyle(context: Context, uri: String): Boolean = kept(context, uri).exists()

    private fun roadsDir(app: Context) = File(app.filesDir, "map-roads")
    private var roadsCounted = 0

    private fun keepRoads(app: Context, x: Int, y: Int, layer: ByteArray) {
        val dir = roadsDir(app)
        keep(File(dir, "$x-$y"), layer)
        synchronized(this) {
            if (roadsCounted++ % 500 != 0) return
        }
        val all = dir.listFiles() ?: return
        if (all.size > MOST_ROADS) all.map { it to it.lastModified() }.sortedBy { it.second }.take(all.size - MOST_ROADS * 3 / 4).forEach { it.first.delete() }
    }

    /** The roads of a tile of [RoadNames.ZOOM], if the map or a route has loaded that tile before. */
    fun roads(app: Context, x: Int, y: Int): RoadTile? = try {
        File(roadsDir(app), "$x-$y").takeIf { it.exists() }?.readBytes()?.let { RoadTile.parse(it) }
    } catch (_: IOException) {
        null
    }

    fun hasRoads(app: Context, x: Int, y: Int): Boolean = File(roadsDir(app), "$x-$y").exists()

    /** Loads one tile for its road names. Uses the internet; true when it worked. */
    fun fetchRoads(app: Context, x: Int, y: Int): Boolean = try {
        val a = tiles ?: fetchStyle(app, MapLook.DAY_STYLE)
        if (a == null) {
            false
        } else {
            load(app, a.replace("{z}", "${RoadNames.ZOOM}").replace("{x}", "$x").replace("{y}", "$y"))
            // A tile without any named road is remembered too.
            if (!hasRoads(app, x, y)) keepRoads(app, x, y, ByteArray(0))
            true
        }
    } catch (_: IOException) {
        false
    }

    private var shared: OkHttpClient? = null

    @Synchronized
    private fun own(app: Context) = shared ?: client(app).also { shared = it }

    /** Loads [url] the way the map does. Returns how many bytes it has. */
    fun load(app: Context, url: String): Long =
        own(app).newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            (r.body?.bytes()?.size ?: 0).toLong()
        }

    private val USER_AGENT = "BYDTripTracker/${BuildConfig.VERSION_NAME} (+${BuildConfig.REPO_URL})"

    /** The address of the tiles with {z}, {x} and {y}, once it is known. */
    @Volatile
    private var tiles: String? = null

    /**
     * Fetches what a style needs besides the tiles, so that the kept map has its letters too; what is on the device
     * already is not fetched again. Returns the address of the tiles with {z}, {x} and {y}.
     */
    fun fetchStyle(app: Context, style: String): String? {
        fun get(url: String): String? = own(app).newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }
        try {
            val json = JSONObject(get(style) ?: return tiles)
            val sources = json.getJSONObject("sources")
            for (name in sources.keys()) {
                val url = sources.getJSONObject(name).optString("url")
                if (url.isEmpty()) continue
                val t = JSONObject(get(url) ?: continue).optJSONArray("tiles")?.optString(0)
                if (t != null && t.endsWith(".pbf")) tiles = t
            }
            json.optString("sprite").takeIf { it.startsWith("https") }?.let { s -> for (end in listOf(".json", ".png")) get(s + end) }
            val fonts = HashSet<String>()
            val layers = json.getJSONArray("layers")
            for (i in 0 until layers.length()) {
                val f = layers.getJSONObject(i).optJSONObject("layout")?.opt("text-font")
                if (f is JSONArray && f.length() > 0 && f.opt(0) is String) fonts.add((0 until f.length()).joinToString(",") { f.getString(it) })
            }
            val glyphs = json.optString("glyphs")
            for (f in fonts) for (range in listOf("0-255", "256-511")) {
                // The engine writes the blank between words the same way.
                get(glyphs.replace("{fontstack}", android.net.Uri.encode(f, ",")).replace("{range}", range))
            }
        } catch (_: JSONException) {
            // Not the style, for example the sign-in page of a Wi-Fi network.
        }
        return tiles
    }
}
