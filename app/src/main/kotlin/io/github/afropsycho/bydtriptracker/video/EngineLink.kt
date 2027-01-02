// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.video.Clip
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.TimeZone
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The engine's own line to the person's Telegram bot, because the app itself does not run while the
 * car is off. It tells in words that something happened, and can be told two things only: to switch
 * the sentry on or off, and to send one clip, after the person was told its size and said yes.
 */
class EngineLink(private val address: String, private val token: String) {
    private val events = ArrayList<JSONObject>()
    private val wake = Semaphore(0)

    @Volatile
    private var closed = false
    private var source: (() -> Triple<EngineConfig, EngineStatus, VideoFiles>)? = null

    val mark: String = mark(token)

    fun start(now: () -> Triple<EngineConfig, EngineStatus, VideoFiles>) {
        source = now
        Thread({
            while (!closed) {
                val busy = ask()
                val left = synchronized(events) { events.isNotEmpty() }
                try {
                    wake.tryAcquire(if (left) 5L else if (busy) 15L else 30L, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                }
            }
        }, "bot-link").apply {
            isDaemon = true
            start()
        }
    }

    /** [sentry] is null where it makes no difference; [atUp] is when it happened, on the uptime clock. */
    fun tell(kind: String, detail: String, sentry: Boolean? = null, atUp: Long = SystemClock.elapsedRealtime(), place: PlaceNote? = null) {
        val e = JSONObject().put("id", "${SystemClock.elapsedRealtimeNanos()}").put("kind", kind).put("detail", detail)
            .put("at", System.currentTimeMillis() - (SystemClock.elapsedRealtime() - atUp)).put("zone", TimeZone.getDefault().id)
        if (sentry != null) e.put("sentry", sentry)
        if (place != null) e.put("lat", place.lat).put("lon", place.lon).put("street", place.street)
        synchronized(events) {
            if (events.size > 50) events.removeAt(0)
            events.add(e)
        }
        wake.release()
    }

    /** Waits until everything is told, but not longer than [mostMs]. */
    fun flush(mostMs: Long) {
        val end = SystemClock.elapsedRealtime() + mostMs
        while (SystemClock.elapsedRealtime() < end && synchronized(events) { events.isNotEmpty() }) {
            try {
                Thread.sleep(300)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    fun close() {
        closed = true
        wake.release()
    }

    /** True when something is going on and the next question should come soon. */
    private fun ask(): Boolean {
        val (c, s, files) = source?.invoke() ?: return false
        val sent = synchronized(events) { events.toList() }
        val body = JSONObject().put("status", s.toJson().apply { remove("link") })
            .put("flags", flags(files)).put("sentry", c.sentry).put("dashcam", c.dashcam).put("events", JSONArray(sent)).toString().toByteArray()
        var h: HttpURLConnection? = null
        try {
            h = URL("$address/car/engine").openConnection() as HttpURLConnection
            h.connectTimeout = 8_000
            h.readTimeout = 15_000
            h.instanceFollowRedirects = false
            h.setRequestProperty("User-Agent", "BYDTripTracker/${BuildConfig.VERSION_NAME}")
            h.setRequestProperty("Content-Type", "application/json")
            h.setRequestProperty("Authorization", "Bearer $token")
            h.doOutput = true
            h.setFixedLengthStreamingMode(body.size)
            h.outputStream.use { it.write(body) }
            if (h.responseCode == 200) {
                val a = JSONObject(h.inputStream.bufferedReader().use { it.readText() })
                synchronized(events) { events.removeAll(sent.toSet()) }
                val wanted = a.optString("send")
                if (wanted.isNotEmpty()) send(files, wanted)
                if (a.has("sentry")) files.writeConfig(files.readConfig().copy(sentry = a.getBoolean("sentry")))
            }
        } catch (_: IOException) {
        } catch (_: JSONException) {
        } finally {
            h?.disconnect()
        }
        return s.mode != EngineMode.IDLE
    }

    private fun flags(files: VideoFiles) = JSONArray(
        files.clips().filter { it.kind == Clip.Kind.FLAGGED }.sortedByDescending { it.startMs }.take(10).map {
            JSONObject().put("name", it.name).put("at", it.startMs).put("ms", it.durationMs).put("reason", it.reason.name).put("size", files.file(it).length())
        },
    )

    /** Only after the person chose this clip in the chat. */
    private fun send(files: VideoFiles, name: String) {
        val f = Clip.parse(name)?.let { files.file(it) }?.takeIf { it.exists() } ?: return
        var h: HttpURLConnection? = null
        try {
            h = URL("$address/car/clip?name=$name").openConnection() as HttpURLConnection
            h.connectTimeout = 8_000
            h.readTimeout = 120_000
            h.instanceFollowRedirects = false
            h.setRequestProperty("User-Agent", "BYDTripTracker/${BuildConfig.VERSION_NAME}")
            h.setRequestProperty("Content-Type", "video/mp4")
            h.setRequestProperty("Authorization", "Bearer $token")
            h.doOutput = true
            h.setFixedLengthStreamingMode(f.length())
            h.outputStream.use { o -> f.inputStream().use { it.copyTo(o) } }
            h.responseCode
        } catch (_: IOException) {
            // The bot tells the person when nothing arrives.
        } finally {
            h?.disconnect()
        }
    }

    companion object {
        fun mark(token: String): String =
            if (token.isEmpty()) "" else MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(4).joinToString("") { "%02x".format(it) }
    }
}
