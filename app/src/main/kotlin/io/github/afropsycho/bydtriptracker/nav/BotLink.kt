// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.nav.BotProtocol
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.SentTarget
import io.github.afropsycho.bydtriptracker.core.nav.Stops
import io.github.afropsycho.bydtriptracker.core.nav.SyncAnswer
import io.github.afropsycho.bydtriptracker.core.nav.TargetEvent
import io.github.afropsycho.bydtriptracker.ui.isOnline
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class BotStatus {
    NOT_PAIRED, CONNECTING, CONNECTED,

    /** The head unit itself has no internet. */
    OFFLINE,

    /** There is internet, but the bot does not answer, as when the provider blocks its address. */
    UNREACHABLE,

    /** The bot no longer knows this car. */
    REJECTED,

    /** Something answers at the address, but it is not the bot. */
    NOT_A_BOT,
}

enum class PairResult { OK, BAD_ADDRESS, WRONG_CODE, OFFLINE, UNREACHABLE, NOT_A_BOT }

/**
 * The line to the person's own Telegram bot. The app asks the bot every ten seconds; nothing can reach
 * the app from outside. Runs with the recording service, on the main thread, with the network calls
 * beside it. The position is sent only when the person asks the bot to save it, and when the car is
 * parked, so that the bot can offer the last parking place.
 */
object BotLink {
    private val _status = MutableStateFlow(BotStatus.NOT_PAIRED)
    val status: StateFlow<BotStatus> = _status.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private var work: Job? = null
    private var context: Context? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var events = listOf<TargetEvent>()
    private var parked: Triple<Double, Double, Long>? = null
    private var gear: String? = null
    private var here = false

    /** What the bot may tell about the car, and whom to say that it arrived. */
    private var report: (suspend () -> String)? = null
    private var reported: () -> Unit = {}

    /** The target being looked up now, and how often that failed for want of internet. */
    private var working: String? = null
    private var tries = 0

    private fun prefs(c: Context) = (c.applicationContext ?: c).getSharedPreferences("bot", Context.MODE_PRIVATE)

    fun address(c: Context): String = prefs(c).getString("address", "") ?: ""

    private fun token(c: Context): String = prefs(c).getString("token", "") ?: ""

    /** Address and key, for the video engine, which has a line of its own. Empty when not paired. */
    fun credentials(c: Context): Pair<String, String> = if (isPaired(c)) address(c) to token(c) else "" to ""

    fun isPaired(c: Context): Boolean = token(c).isNotEmpty()

    /** [service] speaks the app's language, for the window that asks. */
    fun start(service: Context, report: suspend () -> String, reported: () -> Unit) {
        this.report = report
        this.reported = reported
        context = service
        loop?.cancel()
        loop = scope.launch {
            while (true) {
                val again = isPaired(service) && sync(service)
                if (!isPaired(service)) _status.value = BotStatus.NOT_PAIRED
                if (!again) withTimeoutOrNull(EVERY_MS) { wake.receive() }
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        work?.cancel()
        working = null
        context = null
        report = null
    }

    /** Something changed that the bot should know soon. */
    fun hurry() {
        wake.trySend(Unit)
    }

    fun report(e: TargetEvent) {
        events = events + e
        hurry()
    }

    fun onGear(now: String?) {
        if (now == "P" && gear != null && gear != "P") {
            Navigator.position()?.let { parked = Triple(it.lat, it.lon, System.currentTimeMillis()) }
            hurry()
        }
        if (now != null) gear = now
    }

    /** One question to the bot. True when it should be asked again at once. */
    private suspend fun sync(c: Context): Boolean {
        if (!isOnline(c)) {
            _status.value = BotStatus.OFFLINE
            return false
        }
        if (_status.value != BotStatus.CONNECTED) _status.value = BotStatus.CONNECTING
        PlaceStore.load(c)
        val book = PlaceStore.book.value
        val sentEvents = events
        val sentParked = parked
        val at = if (here) Navigator.position()?.let { it.lat to it.lon } else null
        val more = withContext(Dispatchers.IO) {
            try {
                report?.invoke()
            } catch (_: Exception) {
                null
            }
        }
        val r = post(address(c) + "/car/sync", BotProtocol.sync(book, sentEvents, at, sentParked, more ?: "").toByteArray(), token(c))
        val answer: SyncAnswer? = if (r.code == 200) {
            try {
                BotProtocol.parseSync(r.body)
            } catch (_: IllegalArgumentException) {
                null
            }
        } else {
            null
        }
        if (answer == null) {
            _status.value = when (r.code) {
                0 -> BotStatus.UNREACHABLE
                401 -> BotStatus.REJECTED
                in 500..599 -> BotStatus.UNREACHABLE
                else -> BotStatus.NOT_A_BOT
            }
            return false
        }
        // Unpaired while the bot was answering.
        if (!isPaired(c)) return false
        _status.value = BotStatus.CONNECTED
        events = events.filter { e -> sentEvents.none { it === e } }
        if (parked === sentParked) parked = null
        PlaceStore.update(c) { it.synced(book.pending.lastOrNull()?.seq ?: 0, answer.rev, answer.places) }
        if (more != null) reported()
        answer.sentry?.let { on -> withContext(Dispatchers.IO) { EngineControl.change(c) { it.copy(sentry = on) } } }
        answer.target?.let { take(c, it) }
        val asked = answer.locate && at == null && Navigator.position() != null
        here = answer.locate
        return asked
    }

    private fun take(c: Context, t: SentTarget) {
        if (t.id == prefs(c).getString("last", "")) {
            // Shown already, only the bot does not know yet.
            if (events.none { it.target == t.id }) events = events + TargetEvent(t.id, TargetEvent.Type.RECEIVED)
            return
        }
        if (working == t.id) return
        work?.cancel()
        working = t.id
        work = scope.launch {
            try {
                lookUp(c, t)
            } finally {
                if (working == t.id) working = null
            }
        }
    }

    /** Finds the places that came with a name only, then asks the person. */
    private suspend fun lookUp(c: Context, t: SentTarget) {
        // Right after a start the position takes a moment. It is needed to search nearby.
        withTimeoutOrNull(POSITION_WAIT_MS) { while (Navigator.position() == null) delay(500) }
        val at = Navigator.position()
        val map = MapServices(c)
        val stops = ArrayList<Place>()
        for (s in t.stops) {
            val lat = s.lat
            val lon = s.lon
            if (lat != null && lon != null) {
                stops.add(Place(s.name, "", lat, lon))
                continue
            }
            val found = map.search(s.name, at?.lat, at?.lon)
            val place = found.value?.firstOrNull()?.let { map.locate(it).value }
            if (place == null) {
                // Without an answer the bot sends the same again in ten seconds.
                if (found.value == null && ++tries < MAX_TRIES) return
                done(c, t.id)
                report(TargetEvent(t.id, TargetEvent.Type.MISSING, name = s.name))
                return
            }
            stops.add(place)
        }
        done(c, t.id)
        val left = Stops.withoutStart(stops.take(Stops.MAX), t.fromStart, at?.lat, at?.lon)
        report(TargetEvent(t.id, TargetEvent.Type.RECEIVED, dropped = stops.size - left.size))
        IncomingRoutes.offer(c, IncomingRoute(t.id, left, from = t.from))
    }

    private fun done(c: Context, id: String) {
        tries = 0
        prefs(c).edit().putString("last", id).apply()
    }

    /** Pairs with the bot. Without a [code], only the address of the bot already paired changes. */
    suspend fun pair(c: Context, typed: String, code: String): PairResult {
        val address = BotProtocol.address(typed) ?: return PairResult.BAD_ADDRESS
        if (code.isBlank() && isPaired(c)) {
            prefs(c).edit().putString("address", address).apply()
            hurry()
            return PairResult.OK
        }
        if (!isOnline(c)) return PairResult.OFFLINE
        val r = post(address + "/car/pair", BotProtocol.pair(code).toByteArray(), null)
        val token = try {
            if (r.code == 200) BotProtocol.parsePair(r.body) else ""
        } catch (_: IllegalArgumentException) {
            ""
        }
        if (token.isEmpty()) {
            return when {
                r.code == 0 || r.code >= 500 -> PairResult.UNREACHABLE
                r.code == 403 && r.body.contains("\"error\"") -> PairResult.WRONG_CODE
                else -> PairResult.NOT_A_BOT
            }
        }
        prefs(c).edit().putString("address", address).putString("token", token).apply()
        PlaceStore.update(c) { it.pair() }
        _status.value = BotStatus.CONNECTED
        hurry()
        return PairResult.OK
    }

    fun unpair(c: Context) {
        prefs(c).edit().remove("token").apply()
        PlaceStore.update(c) { it.unpair() }
        events = emptyList()
        _status.value = BotStatus.NOT_PAIRED
    }

    /** Sends a file to the person's own Telegram chat. */
    suspend fun sendFile(c: Context, f: File): Boolean {
        val data = withContext(Dispatchers.IO) {
            try {
                f.readBytes()
            } catch (_: IOException) {
                null
            }
        } ?: return false
        return post(address(c) + "/car/file?name=" + f.name, data, token(c)).code == 200
    }

    /** [code] 0: no connection. */
    private class Reply(val code: Int, val body: String)

    private suspend fun post(url: String, data: ByteArray, token: String?): Reply = withContext(Dispatchers.IO) {
        var h: HttpURLConnection? = null
        try {
            h = URL(url).openConnection() as HttpURLConnection
            h.connectTimeout = 8_000
            h.readTimeout = 20_000
            h.instanceFollowRedirects = false
            h.setRequestProperty("User-Agent", "BYDTripTracker/${BuildConfig.VERSION_NAME}")
            h.setRequestProperty("Content-Type", "application/json")
            if (token != null) h.setRequestProperty("Authorization", "Bearer $token")
            h.doOutput = true
            h.setFixedLengthStreamingMode(data.size)
            h.outputStream.use { it.write(data) }
            val code = h.responseCode
            val stream = if (code < 400) h.inputStream else h.errorStream
            Reply(code, stream?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (_: IOException) {
            Reply(0, "")
        } catch (_: IllegalArgumentException) {
            Reply(0, "")
        } finally {
            h?.disconnect()
        }
    }

    private const val EVERY_MS = 10_000L
    private const val POSITION_WAIT_MS = 20_000L
    private const val MAX_TRIES = 3
}
