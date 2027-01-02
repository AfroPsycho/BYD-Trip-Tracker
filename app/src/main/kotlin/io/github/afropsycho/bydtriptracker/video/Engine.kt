// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.Gear
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.MotionDetector
import io.github.afropsycho.bydtriptracker.core.video.PowerGuard
import io.github.afropsycho.bydtriptracker.core.video.ShockDetector
import io.github.afropsycho.bydtriptracker.core.video.VideoQuota
import io.github.afropsycho.bydtriptracker.vehicle.CarExtras
import io.github.afropsycho.bydtriptracker.vehicle.CarWatch
import io.github.afropsycho.bydtriptracker.vehicle.VoltLog
import io.github.afropsycho.bydtriptracker.vehicle.accelerometer
import java.io.File
import java.io.IOException

/**
 * Records the cameras while driving and watches over the parked car. It knows the app only through
 * [VideoFiles]. It runs in a process of its own: a service of the app ([APP]), or one started over
 * ADB ([ADB]), which is the only one that goes on when the car is off and the head unit ends all apps.
 * Nothing here writes anything to the car.
 */
class Engine(
    private val files: VideoFiles,
    private val host: String,
    /** For the car's numbers. */
    carContext: Context,
    /** For the system's services; its package must be that of the running user. */
    private val systemContext: Context,
    private val link: EngineLink?,
    private val onEnd: () -> Unit,
) {
    private val car = CarWatch(carContext)
    private val extras = CarExtras(carContext, 10_000) { }
    private val volts = VoltLog(files.volts)
    private val thread = Thread(::run, "engine")
    private val sensorThread = HandlerThread("jolts").apply { start() }

    @Volatile
    private var running = true

    @Volatile
    private var config = files.readConfig()

    // The cameras and what hangs on them. Only the engine's thread changes these.
    private var grabber: Grabber? = null

    @Volatile
    private var encoder: AvEncoder? = null

    @Volatile
    private var footage: Footage? = null
    private var mode = EngineMode.IDLE
    private var openedUp = 0L
    private var nextOpenUp = 0L
    private var failures = 0

    @Volatile
    private var error = ""

    // Driving: from D or R until P. N changes nothing.
    private var driving = false
    private var lastDriveUp = -1L
    private var lastOnUp = -1L

    // Parked.
    private var offSinceUp = -1L

    /** Sentry while the car is on, or has only just been switched off: somebody is probably in it or getting out. */
    @Volatile
    private var manned = false

    /** The clip being recorded began while [manned]. */
    @Volatile
    private var quiet = false

    @Volatile
    private var mannedClipUp = -1L
    private var guard: PowerGuard? = null
    private var sentryUntilUp = 0L
    private var sentryOver = false
    private var stopped = ""
    private val motion = MotionDetector(Grabber.GREY_W, Grabber.GREY_H)
    private val shock = ShockDetector()

    @Volatile
    private var jolt = 0.0

    @Volatile
    private var seen = ""

    @Volatile
    private var seenUp = 0L

    private var usedBytes = 0L
    private var flagged = 0
    private var freeBytes = 0L
    private var longestSleep = 0L
    private var web: WebServer? = null

    private val jolts = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            lastJoltUp = SystemClock.elapsedRealtime()
            val j = shock.jolt(e.values[0], e.values[1], e.values[2])
            jolt = maxOf(j, jolt * 0.98)
            if (mode == EngineMode.SENTRY || mode == EngineMode.TEST) notePeak(j)
            if ((mode == EngineMode.SENTRY || mode == EngineMode.TEST) && j >= ShockDetector.parkedLimit(config.shock)) noticed(Clip.Reason.KNOCK, "%.1f".format(java.util.Locale.ROOT, j))
        }

        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
    }

    @Volatile
    private var lastJoltUp = 0L
    private var nextJoltTryUp = 0L
    private var joltsSilent = false
    private var joltTries = 0
    private var joltHandler: Handler? = null

    /** The sensor can fall silent when the car is switched off. Asking for it anew may wake it. */
    private fun watchJolts(up: Long) {
        val h = joltHandler ?: return
        val silent = up - lastJoltUp > 5_000
        if (silent != joltsSilent) {
            joltsSilent = silent
            joltTries = 0
            log(if (silent) "the acceleration sensor is silent" else "the acceleration sensor is back")
        }
        // On the Seal U it stays silent until the car is switched on, and then goes on by itself.
        if (!silent || up < nextJoltTryUp || joltTries >= 3) return
        joltTries++
        nextJoltTryUp = up + 30_000
        try {
            val sm = systemContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            sm.unregisterListener(jolts)
            sm.accelerometer()?.let { sm.registerListener(jolts, it, 20_000, h) }
        } catch (e: Exception) {
            log("sensor: $e")
        }
    }

    private var peak = 0.0
    private var peakFromUp = 0L
    private var peakLastUp = 0L

    /** Every knock with its strongest moment, so that the limits can be set by what the car really feels. */
    private fun notePeak(j: Double) {
        val up = SystemClock.elapsedRealtime()
        if (j >= NOTE_JOLT) {
            if (peak == 0.0) peakFromUp = up
            peak = maxOf(peak, j)
            peakLastUp = up
        }
        if (peak > 0 && (up - peakLastUp > 500 || up - peakFromUp > 5_000)) {
            log("knock %.2f m/s2, %d ms".format(java.util.Locale.ROOT, peak, peakLastUp - peakFromUp))
            peak = 0.0
        }
    }

    fun start() = thread.start()

    fun stop() {
        running = false
        thread.interrupt()
    }

    /** From the grabber's or the sensor's thread. */
    private fun noticed(reason: Clip.Reason, detail: String) {
        seen = "$reason $detail"
        seenUp = SystemClock.elapsedRealtime()
        if (mode != EngineMode.SENTRY || seenUp - openedUp <= SETTLE_MS) return
        val f = footage ?: return
        if (!f.flagging) {
            // Waiting in a busy street would otherwise fill the storage.
            if (manned && reason == Clip.Reason.MOTION && mannedClipUp >= 0 && seenUp - mannedClipUp < MANNED_PAUSE_MS) return
            quiet = manned
            if (manned) mannedClipUp = seenUp
        }
        f.flag(reason, goOn = !manned || reason != Clip.Reason.MOTION)
    }

    private fun log(s: String) {
        try {
            if (files.log.length() > 200_000) files.log.renameTo(File(files.log.path + ".old"))
            files.log.appendText("${System.currentTimeMillis()} $host $s\n")
        } catch (_: IOException) {
        }
    }

    private fun run() {
        files.prepare()
        // What a loss of power left behind cannot be read.
        files.root.listFiles()?.filter { it.name.endsWith(Footage.PART) }?.forEach { it.delete() }
        log("start ${BuildConfig.VERSION_NAME}")
        val lock = wakeLock()
        try {
            val sm = systemContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val s = sm?.accelerometer()
            if (s != null) {
                val h = Handler(sensorThread.looper)
                h.post { guardJolts(sm) }
                sm.registerListener(jolts, s, 20_000, h)
                lastJoltUp = SystemClock.elapsedRealtime()
                joltHandler = h
                log("acceleration sensor ${s.name}")
            } else {
                log("no acceleration sensor")
            }
        } catch (e: Exception) {
            log("sensor: $e")
        }
        link?.start { config.let { c -> Triple(c, status(), files) } }
        var unwantedSince = -1L
        var lastUp = SystemClock.elapsedRealtime()
        var lastAwake = SystemClock.uptimeMillis()
        var round = 0
        try {
            while (running) {
                val up = SystemClock.elapsedRealtime()
                val awake = SystemClock.uptimeMillis()
                // Only the difference of the two clocks shows that the processor slept.
                val slept = (up - lastUp) - (awake - lastAwake)
                if (slept > 2_000) {
                    longestSleep = maxOf(longestSleep, slept)
                    log("slept ${slept / 1000} s")
                }
                lastUp = up
                lastAwake = awake

                config = files.readConfig()
                val c = config
                if (c.host.isNotEmpty() && c.host != host) break
                unwantedSince = if (c.wanted || files.looking()) -1 else if (unwantedSince < 0) up else unwantedSince
                if (unwantedSince >= 0 && up - unwantedSince > 10_000) break

                val next = wantedMode(up, c)
                hold(lock, next == EngineMode.SENTRY || next == EngineMode.DRIVE)
                try {
                    step(up, c, next)
                } catch (e: Throwable) {
                    failed(up, e.message ?: e.javaClass.simpleName)
                }
                serveWeb(c)
                volts.add(car.now()?.volts)
                watchLock(up, c)
                watchJolts(up)
                if (round % 15 == 0) measure(c)
                if (round % 2 == 0) files.writeStatus(status())
                round++
                try {
                    Thread.sleep((1_000 - (SystemClock.elapsedRealtime() - up)).coerceIn(50, 1_000))
                } catch (_: InterruptedException) {
                }
            }
        } catch (e: Throwable) {
            log("end: $e")
        }
        closeCamera()
        web?.close()
        link?.close()
        car.close()
        extras.close()
        try {
            (systemContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(jolts)
        } catch (_: Exception) {
        }
        sensorThread.quitSafely()
        hold(lock, false)
        files.writeStatus(EngineStatus(version = BuildConfig.VERSION_CODE))
        log("stop")
        onEnd()
    }

    /** The firmware's own sensor code can throw. Then only the jolts are lost, not the whole engine. */
    private fun guardJolts(sm: SensorManager) {
        while (true) {
            try {
                Looper.loop()
                return
            } catch (e: Throwable) {
                log("jolts: $e")
                sm.unregisterListener(jolts)
            }
        }
    }

    private fun wakeLock(): PowerManager.WakeLock? = try {
        (systemContext.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "btt:engine").apply { setReferenceCounted(false) }
    } catch (e: Exception) {
        log("wake lock: $e")
        null
    }

    private var held = false
    private fun hold(l: PowerManager.WakeLock?, on: Boolean) {
        if (l == null || on == held) return
        try {
            if (on) l.acquire() else l.release()
            held = on
        } catch (e: Exception) {
            log("wake lock: $e")
            held = on
        }
    }

    private fun wantedMode(up: Long, c: EngineConfig): EngineMode {
        val n = car.now()
        val gear = n?.gear
        if (gear == null && (n?.speedKmh ?: 0.0) > 1) driving = true else if (gear != null && gear != Gear.N) driving = gear != Gear.P
        if (driving && (gear != null || (n?.speedKmh ?: 0.0) > 1)) lastDriveUp = up
        // Without a gear only standing still for long tells that the drive is over.
        if (driving && up - lastDriveUp > AFTER_STILL_MS) driving = false
        if (n?.on == true) lastOnUp = up
        offSinceUp = if (n?.off != true) -1 else if (offSinceUp < 0) up else offSinceUp
        if (n?.on == true) {
            sentryOver = false
            stopped = ""
        }
        val parkedOff = offSinceUp >= 0 && up - offSinceUp >= OFF_MS
        manned = !parkedOff

        if (c.sentry && host == ADB && parkedOff && !sentryOver) {
            val g = guard ?: if (PowerGuard.mayStart(n?.volts, n?.batteryPct)) {
                log("sentry on, ${n?.volts} V")
                PowerGuard(up, c.sentryHours * 3_600_000L).also {
                    guard = it
                    sentryUntilUp = up + c.sentryHours * 3_600_000L
                }
            } else if (n?.volts == null && up - offSinceUp < OFF_MS * 3) {
                // The voltage can take a moment.
                return if (mode == EngineMode.SENTRY) mode else EngineMode.IDLE
            } else {
                endSentry(
                    when {
                        n?.volts == null -> PowerGuard.Stop.UNREADABLE
                        n.volts < PowerGuard.LEAST_VOLTS -> PowerGuard.Stop.LOW_12V
                        else -> PowerGuard.Stop.LOW_BATTERY
                    },
                )
                return EngineMode.IDLE
            }
            val stop = g.check(up, n?.volts, n?.batteryPct)
            if (stop == PowerGuard.Stop.NONE) return EngineMode.SENTRY
            endSentry(stop)
        } else if (!parkedOff || !c.sentry) {
            guard = null
            sentryUntilUp = 0
        }
        // Switched off in P: the file is closed before the head unit goes to sleep.
        val over = n?.on == false && (n.gear == null || n.gear == Gear.P)
        if (c.dashcam && !parkedOff && !over && driving) return EngineMode.DRIVE
        // In P with the car on, and on through the half minute after switching it off. The battery guard only begins after that.
        if (c.sentry && !c.test && host == ADB && !driving && !parkedOff) {
            if (n?.on == true && gear == Gear.P) return EngineMode.SENTRY
            if (mode == EngineMode.SENTRY && (offSinceUp >= 0 || gear == null && up - lastOnUp < ON_LOST_MS)) return EngineMode.SENTRY
        }
        if (c.test) return EngineMode.TEST
        return if (files.looking()) EngineMode.LOOK else EngineMode.IDLE
    }

    private var openSinceUp = -1L
    private var lockTold = false

    /** Once per parking, when the car has been off and unlocked for three minutes. */
    private fun watchLock(up: Long, c: EngineConfig) {
        if (offSinceUp < 0) lockTold = false
        val open = offSinceUp >= 0 && extras.now()?.locked == false
        openSinceUp = if (!open) -1 else if (openSinceUp < 0) up else openSinceUp
        if (!c.lockNotice || lockTold || openSinceUp < 0 || up - openSinceUp < 180_000) return
        lockTold = true
        link?.tell("unlocked", "")
    }

    private fun endSentry(why: PowerGuard.Stop) {
        sentryOver = true
        stopped = why.name
        guard = null
        sentryUntilUp = 0
        log("sentry off: $why")
        // First the file is closed and the cameras are given back, then the message goes out.
        closeCamera()
        mode = EngineMode.IDLE
        link?.tell(if (why == PowerGuard.Stop.TIME) "time" else if (why == PowerGuard.Stop.UNREADABLE) "blind" else "power", why.name)
        link?.flush(20_000)
    }

    private fun failed(up: Long, why: String) {
        error = why
        log("camera: $why")
        closeCamera()
        // Another program may have the cameras, for example while reversing.
        failures++
        nextOpenUp = up + minOf(10_000L shl minOf(failures - 1, 5), 300_000L)
    }

    private fun step(up: Long, c: EngineConfig, next: EngineMode) {
        val record = next == EngineMode.DRIVE || next == EngineMode.SENTRY
        val wasRecording = mode == EngineMode.DRIVE || mode == EngineMode.SENTRY
        if (next != mode) {
            if (mode != EngineMode.IDLE || next != EngineMode.IDLE) log("$mode -> $next")
            if (wasRecording || next == EngineMode.IDLE) {
                // Another kind of file, or none: the encoder begins anew. The cameras stay open where they are still needed.
                if (record && wasRecording && grabber != null) closeFiles() else closeCamera()
                nextOpenUp = 0
                failures = 0
            }
            motion.reset()
            mode = next
        }
        if (next == EngineMode.IDLE) return
        if (grabber == null) {
            if (up < nextOpenUp) return
            val g = Grabber(::onGrey)
            grabber = g
            openedUp = up
            g.start()
        }
        val g = grabber ?: return
        g.wantGrey = next == EngineMode.SENTRY || next == EngineMode.TEST
        if (g.lastFrameUp == 0L && up - openedUp > 10_000) throw IOException("no picture comes")
        if (g.lastFrameUp > 0 && up - g.lastFrameUp > 10_000) throw IOException("the picture stopped")
        if (g.frames > 50 && error.isNotEmpty() && !error.startsWith("write")) {
            error = ""
            failures = 0
        }
        if (record && encoder == null && g.frames > 0) {
            if (files.root.usableSpace < LEAST_FREE) {
                makeRoom(c)
                if (files.root.usableSpace < LEAST_FREE) throw IOException("storage full")
            }
            val f = Footage(files, c.boot, next == EngineMode.DRIVE, { encoder }, ::onClip) {
                error = it
                log(it)
            }
            val e = AvEncoder(c.fine, c.audio && next == EngineMode.DRIVE, if (next == EngineMode.SENTRY) SENTRY_SHARE else 1.0, f::add)
            encoder = e
            footage = f
            if (e.error.isNotEmpty()) log(e.error)
            g.setEncoder(e.surface, e.width, e.height)
        }
        encoder?.error?.takeIf { it.startsWith("encoder") }?.let { throw IOException(it) }
        val asked = files.takeFlag()
        if (asked != null) footage?.flag(if (next == EngineMode.SENTRY && asked == Clip.Reason.SHOCK) Clip.Reason.KNOCK else asked)
        if (files.looking()) savePicture(g)
    }

    private fun onGrey(grey: ByteArray) {
        val v = motion.look(grey, config.motion)
        if (v >= 0) noticed(Clip.Reason.MOTION, v.toString())
    }

    private fun savePicture(g: Grabber) {
        val p = g.picture() ?: return
        try {
            val part = File(files.live.path + ".new")
            part.outputStream().use { p.compress(Bitmap.CompressFormat.JPEG, 75, it) }
            part.renameTo(files.live)
        } catch (_: IOException) {
        } finally {
            p.recycle()
        }
    }

    private fun closeCamera() {
        val g = grabber
        closeFiles()
        grabber = null
        g?.close()
    }

    private fun closeFiles() {
        val e = encoder
        try {
            if (e != null) grabber?.setEncoder(null, 0, 0)
        } catch (_: Exception) {
        }
        e?.close()
        footage?.close()
        footage = null
        encoder = null
    }

    /** From the encoder's thread. */
    private fun onClip(c: Clip) {
        if (c.kind == Clip.Kind.FLAGGED) {
            log("clip ${c.name}")
            if (!c.sentry || !quiet) link?.tell("flag", c.reason.name)
        }
        if (c.passing) makeRoom(config)
    }

    private val room = Any()
    private fun makeRoom(c: EngineConfig) = synchronized(room) {
        val all = files.clips().map { it to files.file(it).length() }
        val drives = all.filter { it.first.passing }.sumOf { it.second }
        // When the storage itself runs out, drives get less than their share.
        val short = (LEAST_FREE * 2 - files.root.usableSpace).coerceAtLeast(0)
        val old = VideoQuota.toDelete(all, minOf(c.quotaGb * GB, (drives - short).coerceAtLeast(0)))
        if (old.isNotEmpty()) {
            files.delete(old)
            link?.tell("quota", c.quotaGb.toString())
        }
    }

    private fun measure(c: EngineConfig) {
        val all = files.clips()
        usedBytes = all.filter { it.passing }.sumOf { files.file(it).length() }
        flagged = all.count { it.kind == Clip.Kind.FLAGGED }
        freeBytes = files.root.usableSpace
        if (usedBytes > c.quotaGb * GB) makeRoom(c)
    }

    private fun serveWeb(c: EngineConfig) {
        val want = c.web && c.webHash.isNotEmpty()
        if (want && web == null) {
            web = try {
                WebServer(files, { config }, ::status).also { it.start() }
            } catch (e: IOException) {
                log("web: ${e.message}")
                null
            }
        } else if (!want && web != null) {
            web?.close()
            web = null
        }
    }

    private var lastFrames = 0L
    private var lastFramesUp = 0L
    private var fps = 0.0

    @Synchronized
    private fun status(): EngineStatus {
        val up = SystemClock.elapsedRealtime()
        val g = grabber
        val frames = g?.frames ?: 0
        if (up - lastFramesUp >= 1_500) {
            fps = if (frames >= lastFrames) (frames - lastFrames) * 1000.0 / (up - lastFramesUp) else 0.0
            lastFrames = frames
            lastFramesUp = up
        }
        val n = car.now()
        val x = extras.now()
        return EngineStatus(
            atUp = up, host = host, version = BuildConfig.VERSION_CODE, mode = mode, recording = encoder?.ready == true, fps = fps, size = g?.size ?: "",
            error = error, volts = n?.volts, batteryPct = n?.batteryPct, stopped = stopped, sentryUntilUp = sentryUntilUp, usedBytes = usedBytes,
            flagged = flagged, seen = seen, seenUp = seenUp, jolt = jolt, longestSleepMs = longestSleep, freeBytes = freeBytes,
            web = web?.address() ?: "", link = link?.mark ?: "",
            fuelPct = x?.fuelPct, chargeKw = x?.chargeKw, chargeLeftMin = x?.chargeLeftMin,
        )
    }

    companion object {
        const val APP = "app"
        const val ADB = "adb"
        const val GB = 1_000_000_000L

        /** Below this nothing is recorded any more. */
        const val LEAST_FREE = 300_000_000L

        /** Below this the person is warned. */
        const val LITTLE_FREE = 1_500_000_000L
        /** Above the noise of the sensor. */
        private const val NOTE_JOLT = 0.08
        private const val SENTRY_SHARE = 0.6
        private const val OFF_MS = 30_000L
        private const val ON_LOST_MS = 30_000L
        private const val MANNED_PAUSE_MS = 150_000L
        private const val AFTER_STILL_MS = 300_000L

        /** The picture needs a moment until the brightness is right. */
        private const val SETTLE_MS = 6_000L
    }
}
