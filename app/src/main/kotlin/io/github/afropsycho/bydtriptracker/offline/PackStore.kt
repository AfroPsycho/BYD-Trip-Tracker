// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.offline

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.MapBox
import io.github.afropsycho.bydtriptracker.core.offline.PackFile
import io.github.afropsycho.bydtriptracker.core.offline.PackIndex
import io.github.afropsycho.bydtriptracker.core.offline.Tiles
import io.github.afropsycho.bydtriptracker.ui.MapLook
import io.github.afropsycho.bydtriptracker.ui.isOnline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

enum class PackState { WAITING, NO_NETWORK, NO_WIFI, LOADING, CHECKING, NO_ROOM, FAILED }

data class PackProgress(val state: PackState, val done: Long = 0, val of: Long = 0)

/** What is on the device. [date] is the day the pack was made. */
data class Installed(val name: String, val title: String, val date: String, val bytes: Long)

/** Keeps the offline packs: fetches them one after the other, goes on where it stopped, and removes them. */
object PackStore {
    const val USER_AGENT = "BYDTripTracker/${BuildConfig.VERSION_NAME} (+${BuildConfig.REPO_URL})"
    private const val BASE = "${BuildConfig.REPO_URL}/releases/download/offline-data/"

    /** Left free on the head unit in any case. */
    private const val RESERVE = 500L * 1024 * 1024
    private const val AREA = "area-"
    const val AREA_MOST_TILES = 3_000
    private const val AREA_MOST_BYTES = 50L * 1024 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null

    private val _progress = MutableStateFlow<Map<String, PackProgress>>(emptyMap())
    val progress: StateFlow<Map<String, PackProgress>> = _progress.asStateFlow()

    private val _installed = MutableStateFlow<List<Installed>>(emptyList())
    val installed: StateFlow<List<Installed>> = _installed.asStateFlow()

    private val _index = MutableStateFlow<PackIndex?>(null)

    /** What can be downloaded; null until it is known. */
    val index: StateFlow<PackIndex?> = _index.asStateFlow()

    private fun dir(c: Context) = File(c.applicationContext.filesDir, "offline").apply { mkdirs() }
    private fun sp(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences("packs", Context.MODE_PRIVATE)

    fun route(c: Context) = File(dir(c), PackIndex.ROUTE)
    fun search(c: Context) = File(dir(c), "search-tr.db")
    fun freeBytes(c: Context): Long = dir(c).usableSpace

    /** The map files, the most detailed and smallest first. */
    fun maps(c: Context): List<File> = dir(c).listFiles().orEmpty()
        .filter { it.name.startsWith(AREA) && it.name.endsWith(".db") || it.name.startsWith("map-") && it.name.endsWith(".pmtiles") }
        .sortedBy { if (it.name == PackIndex.ALL_MAP) 0 else 1 }

    /** Goes on with what was not finished when the app last ended. */
    fun start(context: Context) {
        val c = context.applicationContext
        refreshInstalled(c)
        if (queue(c).isNotEmpty()) work(c)
    }

    private fun refreshInstalled(c: Context) {
        val sp = sp(c)
        _installed.value = sp.all.keys.filter { it.startsWith("have:") }.mapNotNull { k ->
            val v = (sp.getString(k, null) ?: return@mapNotNull null).split("|")
            Installed(k.removePrefix("have:"), v.getOrElse(2) { "" }, v[0], v.getOrNull(1)?.toLongOrNull() ?: 0)
        }.sortedBy { it.title }
    }

    private fun queue(c: Context): List<String> = (sp(c).getString("queue", "") ?: "").split("\n").filter { it.isNotEmpty() }

    private fun setQueue(c: Context, q: List<String>) = sp(c).edit().putString("queue", q.joinToString("\n")).apply()

    /** Asks what there is. Keeps the last answer for when there is no internet. */
    suspend fun loadIndex(context: Context): Boolean {
        val c = context.applicationContext
        val kept = File(dir(c), "index.json")
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            try {
                val text = (URL(BASE + "index.json").openConnection() as HttpURLConnection).run {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", USER_AGENT)
                    if (responseCode != 200) throw IOException("HTTP $responseCode")
                    inputStream.bufferedReader().use { it.readText() }
                }
                _index.value = PackIndex.parse(text)
                kept.writeText(text)
                true
            } catch (_: Exception) {
                if (_index.value == null && kept.exists()) {
                    _index.value = try {
                        PackIndex.parse(kept.readText())
                    } catch (_: Exception) {
                        null
                    }
                }
                false
            }
        }
    }

    fun titleOf(name: String, index: PackIndex?): String = index?.provinces?.firstOrNull { it.file == name }?.name ?: ""

    fun get(context: Context, name: String) {
        val c = context.applicationContext
        synchronized(this) {
            if (name !in queue(c)) setQueue(c, queue(c) + name)
        }
        show(name, PackProgress(PackState.WAITING))
        work(c)
    }

    /** Stops a download. What has come so far is thrown away only with [forget]. */
    fun cancel(context: Context, name: String, forget: Boolean) {
        val c = context.applicationContext
        synchronized(this) {
            setQueue(c, queue(c) - name)
            worker?.cancel()
            worker = null
        }
        _progress.value = _progress.value - name
        if (forget) File(dir(c), "$name.part").delete()
        if (queue(c).isNotEmpty()) work(c)
    }

    fun remove(context: Context, name: String) {
        val c = context.applicationContext
        scope.launch {
            letGo(name)
            File(dir(c), if (name == PackIndex.SEARCH) search(c).name else name).delete()
            sp(c).edit().remove("have:$name").apply()
            MapFiles.reload()
            refreshInstalled(c)
        }
    }

    private fun letGo(name: String) {
        when (name) {
            PackIndex.ROUTE -> OfflineRouter.close()
            PackIndex.SEARCH -> OfflineSearch.close()
            else -> MapFiles.reload()
        }
    }

    private fun show(name: String, p: PackProgress) {
        synchronized(_progress) { _progress.value = _progress.value + (name to p) }
    }

    private fun work(c: Context) {
        synchronized(this) {
            if (worker?.isActive == true) return
            worker = scope.launch { runQueue(c) }
        }
    }

    private suspend fun runQueue(c: Context) {
        val skipped = HashSet<String>()
        while (coroutineContext.isActive) {
            val name = synchronized(this) { queue(c) }.firstOrNull { it !in skipped } ?: return
            val wait = blocked(c)
            if (wait != null) {
                show(name, PackProgress(wait, File(dir(c), "$name.part").length()))
                delay(10_000)
                continue
            }
            try {
                if (name.startsWith(AREA)) area(c, name) else file(c, name)
                synchronized(this) { setQueue(c, queue(c) - name) }
                synchronized(_progress) { _progress.value = _progress.value - name }
                MapFiles.reload()
                refreshInstalled(c)
            } catch (_: NoRoom) {
                show(name, PackProgress(PackState.NO_ROOM))
                skipped.add(name)
            } catch (_: Broken) {
                show(name, PackProgress(PackState.FAILED))
                skipped.add(name)
            } catch (_: IOException) {
                // The connection was lost: go on from here in a moment.
                show(name, PackProgress(PackState.NO_NETWORK, File(dir(c), "$name.part").length()))
                delay(10_000)
            }
        }
    }

    private class NoRoom : Exception()
    private class Broken : Exception()

    private fun blocked(c: Context): PackState? {
        if (!isOnline(c)) return PackState.NO_NETWORK
        if (!Prefs(c).offlineWifiOnly) return null
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifi = cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        return if (wifi) null else PackState.NO_WIFI
    }

    private suspend fun file(c: Context, name: String) {
        if (_index.value == null) loadIndex(c)
        val want: PackFile = (_index.value ?: throw IOException("no list yet")).files[name] ?: throw Broken()
        val part = File(dir(c), "$name.part")
        // A part of an older pack does not fit the new one.
        if (sp(c).getString("part:$name", "") != want.sha256) {
            part.delete()
            sp(c).edit().putString("part:$name", want.sha256).apply()
        }
        // The search database is packed and grows to about three times its size.
        val needed = want.bytes * (if (name.endsWith(".gz")) 4 else 1) - part.length()
        if (freeBytes(c) - needed < RESERVE) throw NoRoom()
        if (part.length() < want.bytes) download(c, name, part, want.bytes)
        show(name, PackProgress(PackState.CHECKING, want.bytes, want.bytes))
        if (part.length() != want.bytes || sha256(part) != want.sha256) {
            part.delete()
            // Most likely the packs were replaced a moment ago: the next try reads the list again.
            _index.value = null
            val tries = sp(c).getInt("tries:$name", 0) + 1
            sp(c).edit().putInt("tries:$name", if (tries >= 2) 0 else tries).apply()
            throw if (tries >= 2) Broken() else IOException("not what was expected")
        }
        letGo(name)
        if (name == PackIndex.SEARCH) {
            val out = File(dir(c), "search-tr.db.new")
            GZIPInputStream(part.inputStream().buffered()).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            part.delete()
            if (!out.renameTo(search(c))) throw Broken()
        } else {
            if (name.startsWith("map-")) styles(c)
            if (!part.renameTo(File(dir(c), name))) throw Broken()
        }
        sp(c).edit().putString("have:$name", "${want.date}|${want.bytes}|${titleOf(name, _index.value)}").remove("part:$name").remove("tries:$name").apply()
    }

    private fun styles(c: Context): String? = try {
        MapFiles.fetchStyles(c, listOf(MapLook.DAY_STYLE, MapLook.NIGHT_STYLE))
    } catch (e: org.json.JSONException) {
        throw IOException(e)
    }

    private suspend fun download(c: Context, name: String, part: File, total: Long) {
        val have = part.length()
        val con = URL(BASE + name).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10_000
            con.readTimeout = 30_000
            con.setRequestProperty("User-Agent", USER_AGENT)
            con.setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) con.setRequestProperty("Range", "bytes=$have-")
            val code = con.responseCode
            if (code == 404) throw Broken()
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            RandomAccessFile(part, "rw").use { out ->
                var at = if (code == 206) have else 0L
                out.setLength(at)
                out.seek(at)
                val buffer = ByteArray(1 shl 16)
                var told = 0L
                con.inputStream.use { i ->
                    while (true) {
                        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
                        val n = i.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        at += n
                        if (at - told > 1_000_000) {
                            told = at
                            show(name, PackProgress(PackState.LOADING, at, total))
                            blocked(c)?.let { throw IOException("the network changed") }
                        }
                    }
                }
            }
        } finally {
            con.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val b = ByteArray(1 shl 18)
            while (true) {
                val n = i.read(b)
                if (n < 0) break
                d.update(b, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------- the area on screen, from OpenFreeMap itself ----------

    /** Fetches the tiles of [box]. Kept small, because OpenFreeMap is a free service. */
    fun getArea(context: Context, box: MapBox, title: String) {
        val name = AREA + System.currentTimeMillis() + ".db"
        sp(context).edit().putString("box:$name", "${box.south}|${box.west}|${box.north}|${box.east}|${title.replace('|', ' ')}").apply()
        get(context, name)
    }

    private suspend fun area(c: Context, name: String) {
        val b = (sp(c).getString("box:$name", null) ?: throw Broken()).split("|")
        val box = MapBox(b[0].toDouble(), b[1].toDouble(), b[2].toDouble(), b[3].toDouble())
        val depth = Tiles.depthFor(box, AREA_MOST_TILES) ?: throw Broken()
        if (freeBytes(c) < RESERVE + AREA_MOST_BYTES) throw NoRoom()
        val template = styles(c) ?: throw IOException("no tiles address")
        val client = MapFiles.client(c)
        val part = File(dir(c), "$name.part")
        val db = SQLiteDatabase.openOrCreateDatabase(part, null)
        var bytes = 0L
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS tiles(z INTEGER, x INTEGER, y INTEGER, data BLOB, PRIMARY KEY(z, x, y)) WITHOUT ROWID")
            val all = Tiles.cover(box, depth)
            for ((i, t) in all.withIndex()) {
                if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
                val (z, x, y) = t
                val there = db.rawQuery("SELECT length(data) FROM tiles WHERE z=$z AND x=$x AND y=$y", null).use { if (it.moveToFirst()) it.getLong(0) else -1 }
                if (there >= 0) {
                    bytes += there
                    continue
                }
                if (bytes > AREA_MOST_BYTES) break
                val url = template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
                client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                    if (r.code == 404 || r.code == 204) return@use
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val data = r.body?.bytes() ?: return@use
                    bytes += data.size
                    db.execSQL("INSERT OR REPLACE INTO tiles VALUES(?,?,?,?)", arrayOf<Any>(z, x, y, data))
                }
                if (i % 20 == 0) show(name, PackProgress(PackState.LOADING, i.toLong(), all.size.toLong()))
            }
        } finally {
            db.close()
        }
        if (!part.renameTo(File(dir(c), name))) throw Broken()
        val today = java.time.LocalDate.now().toString()
        sp(c).edit().putString("have:$name", "$today|$bytes|${b.getOrElse(4) { "" }}").remove("box:$name").apply()
    }
}
