// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.offline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import io.github.afropsycho.bydtriptracker.core.offline.PmTiles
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
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Answers the map engine's requests for OpenFreeMap from files on the device where they are there:
 * tiles out of the downloaded packs, and the style, letters and symbols as they last came. Everything
 * else goes to the internet as usual.
 */
object MapFiles {
    private const val HOST = "tiles.openfreemap.org"
    private const val FRESH_MS = 24 * 3_600_000L
    private val TILE = Regex("/planet/[^/]+/(\\d+)/(\\d+)/(\\d+)\\.pbf")

    private var installed = false
    private var sources: List<Source>? = null

    private class Source(val tile: (Int, Int, Int) -> ByteArray?, val close: () -> Unit)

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
            tile(app, z.toInt(), x.toInt(), y.toInt())?.let { return ok(request, it, "application/x-protobuf") }
            if (!isOnline(app)) throw IOException("no internet, and this tile is not on the device")
            return chain.proceed(request)
        }
        val kept = kept(app, request.url.toString())
        val online = isOnline(app)
        if (kept.exists() && (!online || System.currentTimeMillis() - kept.lastModified() < FRESH_MS)) return ok(request, kept.readBytes(), typeOf(request))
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

    /** The packs were changed: they are opened again at the next tile. */
    @Synchronized
    fun reload() {
        sources?.forEach { it.close() }
        sources = null
    }

    private fun tile(app: Context, z: Int, x: Int, y: Int): ByteArray? {
        val all = synchronized(this) { sources ?: open(app).also { sources = it } }
        for (s in all) {
            try {
                s.tile(z, x, y)?.let { return it }
            } catch (_: Exception) {
                // Closed or damaged: the next one, or the internet.
            }
        }
        return null
    }

    private fun open(app: Context): List<Source> = PackStore.maps(app).mapNotNull { f ->
        try {
            if (f.name.endsWith(".pmtiles")) {
                val p = PmTiles(f)
                Source(p::tile, p::close)
            } else {
                val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
                Source(
                    { z, x, y ->
                        db.rawQuery("SELECT data FROM tiles WHERE z=? AND x=? AND y=?", arrayOf("$z", "$x", "$y")).use { c ->
                            if (c.moveToFirst()) c.getBlob(0) else null
                        }
                    },
                    db::close,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches what both styles need besides the tiles, so that an offline map has its letters too.
     * Returns the address of the tiles with {z}, {x} and {y}.
     */
    fun fetchStyles(app: Context, styles: List<String>): String? {
        val client = client(app)
        fun get(url: String): String? = client.newCall(Request.Builder().url(url).header("User-Agent", PackStore.USER_AGENT).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }
        var tiles: String? = null
        for (style in styles) {
            val json = org.json.JSONObject(get(style) ?: continue)
            val sources = json.getJSONObject("sources")
            for (name in sources.keys()) {
                val url = sources.getJSONObject(name).optString("url")
                if (url.isEmpty()) continue
                val t = org.json.JSONObject(get(url) ?: continue).optJSONArray("tiles")?.optString(0)
                if (t != null && t.endsWith(".pbf")) tiles = t
            }
            json.optString("sprite").takeIf { it.startsWith("https") }?.let { s ->
                for (end in listOf(".json", ".png", "@2x.json", "@2x.png")) get(s + end)
            }
            val fonts = HashSet<String>()
            val layers = json.getJSONArray("layers")
            for (i in 0 until layers.length()) {
                val f = layers.getJSONObject(i).optJSONObject("layout")?.opt("text-font")
                if (f is org.json.JSONArray && f.length() > 0 && f.opt(0) is String) fonts.add((0 until f.length()).joinToString(",") { f.getString(it) })
            }
            val glyphs = json.optString("glyphs")
            for (f in fonts) for (range in listOf("0-255", "256-511", "512-767", "8192-8447")) {
                // The engine writes the blank between words the same way.
                get(glyphs.replace("{fontstack}", android.net.Uri.encode(f, ",")).replace("{range}", range))
            }
        }
        return tiles
    }
}
