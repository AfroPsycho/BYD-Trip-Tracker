// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.Sensitivity
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * What the recording engine shall do. It is a file, because the engine can run in a process of its own
 * that outlives the app; both read it, and a change from Telegram is written by whichever gets it.
 */
data class EngineConfig(
    val dashcam: Boolean = false,
    val sentry: Boolean = false,
    /** Sentry looks and tells what it sees, but records nothing; works while the car is on. */
    val test: Boolean = false,
    val audio: Boolean = false,
    /** 1920×1440 at 4 Mbit/s, or 2560×1920 at 8. */
    val fine: Boolean = false,
    val quotaGb: Int = 5,
    val motion: Sensitivity = Sensitivity.MEDIUM,
    val shock: Sensitivity = Sensitivity.MEDIUM,
    val sentryHours: Int = 4,
    val web: Boolean = false,
    /** Tell through Telegram when the car was left unlocked. */
    val lockNotice: Boolean = false,
    /** Of the password, with [salt]; the password itself is kept nowhere. */
    val webHash: String = "",
    val salt: String = "",
    /** Which start of the head unit this is, as the system counts them. */
    val boot: Int = 0,
    /** Which engine shall run, "app" or "adb". The other one ends itself. */
    val host: String = "",
    /** Language of the web pages. */
    val lang: String = "tr",
) {
    /** Whether an engine is needed at all. */
    val wanted: Boolean get() = dashcam || sentry || test || web || lockNotice

    fun toJson(): String = JSONObject()
        .put("dashcam", dashcam).put("sentry", sentry).put("test", test).put("audio", audio).put("fine", fine)
        .put("quotaGb", quotaGb).put("motion", motion.name).put("shock", shock.name).put("sentryHours", sentryHours)
        .put("web", web).put("lockNotice", lockNotice).put("webHash", webHash).put("salt", salt).put("boot", boot).put("host", host).put("lang", lang)
        .toString()

    companion object {
        fun parse(s: String): EngineConfig {
            val j = JSONObject(s)
            fun level(k: String) = Sensitivity.values().firstOrNull { it.name == j.optString(k) } ?: Sensitivity.MEDIUM
            return EngineConfig(
                dashcam = j.optBoolean("dashcam"), sentry = j.optBoolean("sentry"), test = j.optBoolean("test"),
                audio = j.optBoolean("audio"), fine = j.optBoolean("fine"), quotaGb = j.optInt("quotaGb", 5).coerceIn(1, 200),
                motion = level("motion"), shock = level("shock"), sentryHours = j.optInt("sentryHours", 4).coerceIn(1, 72),
                web = j.optBoolean("web"), lockNotice = j.optBoolean("lockNotice"), webHash = j.optString("webHash"), salt = j.optString("salt"), boot = j.optInt("boot"),
                host = j.optString("host"), lang = j.optString("lang", "tr"),
            )
        }
    }
}

enum class EngineMode { IDLE, DRIVE, SENTRY, TEST, LOOK }

/** What the engine says about itself, every two seconds. */
data class EngineStatus(
    /** On the uptime clock. */
    val atUp: Long = 0,
    /** "app" or "adb". */
    val host: String = "",
    val version: Int = 0,
    val mode: EngineMode = EngineMode.IDLE,
    val recording: Boolean = false,
    /** Pictures per second that really arrive. */
    val fps: Double = 0.0,
    val size: String = "",
    val error: String = "",
    val volts: Double? = null,
    val batteryPct: Double? = null,
    /** Why sentry ended or did not begin, as a name of PowerGuard.Stop. */
    val stopped: String = "",
    val sentryUntilUp: Long = 0,
    val usedBytes: Long = 0,
    val flagged: Int = 0,
    /** The last thing test mode or sentry noticed, for example "MOTION 2". */
    val seen: String = "",
    val seenUp: Long = 0,
    val jolt: Double = 0.0,
    /** The longest pause in which the processor slept, in ms. */
    val longestSleepMs: Long = 0,
    val freeBytes: Long = 0,
    /** Where the web page is, when it is served. */
    val web: String = "",
    /** Tells two bot keys apart without giving them away. */
    val link: String = "",
    val fuelPct: Double? = null,
    /** Live while charging. */
    val chargeKw: Double? = null,
    val chargeLeftMin: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("atUp", atUp).put("host", host).put("version", version).put("mode", mode.name).put("recording", recording)
        .put("fps", fps).put("size", size).put("error", error).put("volts", volts ?: JSONObject.NULL).put("batteryPct", batteryPct ?: JSONObject.NULL)
        .put("stopped", stopped).put("sentryUntilUp", sentryUntilUp).put("usedBytes", usedBytes).put("flagged", flagged)
        .put("seen", seen).put("seenUp", seenUp).put("jolt", jolt).put("longestSleepMs", longestSleepMs)
        .put("freeBytes", freeBytes).put("web", web).put("link", link)
        .put("fuelPct", fuelPct ?: JSONObject.NULL).put("chargeKw", chargeKw ?: JSONObject.NULL).put("chargeLeftMin", chargeLeftMin ?: JSONObject.NULL)

    companion object {
        fun parse(s: String): EngineStatus {
            val j = JSONObject(s)
            fun num(k: String) = if (j.isNull(k)) null else j.optDouble(k).takeIf { !it.isNaN() }
            return EngineStatus(
                atUp = j.optLong("atUp"), host = j.optString("host"), version = j.optInt("version"),
                mode = EngineMode.values().firstOrNull { it.name == j.optString("mode") } ?: EngineMode.IDLE,
                recording = j.optBoolean("recording"), fps = j.optDouble("fps", 0.0), size = j.optString("size"), error = j.optString("error"),
                volts = num("volts"), batteryPct = num("batteryPct"), stopped = j.optString("stopped"), sentryUntilUp = j.optLong("sentryUntilUp"),
                usedBytes = j.optLong("usedBytes"), flagged = j.optInt("flagged"), seen = j.optString("seen"), seenUp = j.optLong("seenUp"),
                jolt = j.optDouble("jolt", 0.0), longestSleepMs = j.optLong("longestSleepMs"),
                freeBytes = j.optLong("freeBytes"), web = j.optString("web"), link = j.optString("link"),
                fuelPct = num("fuelPct"), chargeKw = num("chargeKw"), chargeLeftMin = num("chargeLeftMin")?.toInt(),
            )
        }
    }
}

/** Where the car was last, as the app saw it. */
data class PlaceNote(
    val lat: Double,
    val lon: Double,
    /** Empty when it is not known. */
    val street: String,
    val atUp: Long,
    val boot: Int,
) {
    fun toJson(): JSONObject = JSONObject().put("lat", lat).put("lon", lon).put("street", street).put("atUp", atUp).put("boot", boot)

    companion object {
        fun parse(s: String): PlaceNote = JSONObject(s).let { PlaceNote(it.getDouble("lat"), it.getDouble("lon"), it.optString("street"), it.optLong("atUp"), it.optInt("boot")) }
    }
}

/** The folder that the app and the engine share. [root] lies in the app's folder on the shared storage. */
class VideoFiles(val root: File) {
    val config = File(root, "config.json")
    private val status = File(root, "status.json")
    val log = File(root, "engine.log")

    /** A picture of now, renewed while [look] is touched again and again. */
    val live = File(root, "live.jpg")
    private val look = File(root, "look")
    private val flag = File(root, "flag")
    private val place = File(root, "place.json")

    /** See VoltLog. */
    val volts = File(root, "volts.csv")

    fun prepare() {
        root.mkdirs()
    }

    fun readConfig(): EngineConfig = try {
        EngineConfig.parse(config.readText())
    } catch (_: Exception) {
        EngineConfig()
    }

    fun writeConfig(c: EngineConfig) = replace(config, c.toJson())

    fun readStatus(): EngineStatus? = try {
        EngineStatus.parse(status.readText())
    } catch (_: Exception) {
        null
    }

    fun writeStatus(s: EngineStatus) = replace(status, s.toJson().toString())

    fun writePlace(p: PlaceNote) = replace(place, p.toJson().toString())

    fun readPlace(): PlaceNote? = try {
        PlaceNote.parse(place.readText())
    } catch (_: Exception) {
        null
    }

    /** Asks for live pictures for the next seconds. */
    fun wantLook() = touch(look, "")

    fun looking(): Boolean = look.exists() && Math.abs(System.currentTimeMillis() - look.lastModified()) < 6_000

    /** Asks for a flagged clip around now. */
    fun wantFlag(reason: Clip.Reason) = touch(flag, reason.name)

    fun takeFlag(): Clip.Reason? {
        if (!flag.exists()) return null
        val old = Math.abs(System.currentTimeMillis() - flag.lastModified()) > 10_000
        val r = try {
            flag.readText()
        } catch (_: IOException) {
            return null
        }
        flag.delete()
        return if (old) null else Clip.Reason.values().firstOrNull { it.name == r }
    }

    fun clips(): List<Clip> = root.list().orEmpty().mapNotNull { Clip.parse(it) }

    fun file(c: Clip) = File(root, c.name)

    fun delete(list: List<Clip>) = list.forEach { file(it).delete() }

    /** Keeps the slices of a trip from being overwritten, or lets them go again. */
    fun keep(list: List<Clip>, keep: Boolean) {
        for (c in list) {
            val to = c.kept(keep) ?: continue
            file(c).renameTo(file(to))
        }
    }

    private fun touch(f: File, text: String) {
        try {
            root.mkdirs()
            f.writeText(text)
            f.setLastModified(System.currentTimeMillis())
        } catch (_: IOException) {
        }
    }

    private fun replace(f: File, text: String) {
        try {
            root.mkdirs()
            val part = File(f.path + ".new")
            part.writeText(text)
            if (!part.renameTo(f)) f.writeText(text)
        } catch (_: IOException) {
            // The storage is full or gone; the next time may work.
        }
    }
}
