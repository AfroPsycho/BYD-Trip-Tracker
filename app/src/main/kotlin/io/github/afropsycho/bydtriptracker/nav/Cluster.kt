// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.nav.ClusterCard
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import io.github.afropsycho.bydtriptracker.ui.ClusterMap
import io.github.afropsycho.bydtriptracker.video.AdbState
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Guidance on the instrument cluster: our own map, or BYD's own card with the arrow. For the map the cluster
 * is switched to projection, which makes BYD's container service open a display to draw on. For the card the
 * texts go to BYD's map service as a broadcast. The switching is done over ADB, because an app may not do it.
 *
 * The cluster stays switched when the app ends. So a small script outside the app does the switching and
 * watches a file the app keeps writing to: two and a half seconds without a change, and it brings the normal view back.
 * All public functions run on the main thread.
 */
object Cluster {
    private enum class Phase { SHUT, OPENING, OPEN, SHUTTING }

    private val adb = Executors.newSingleThreadExecutor()
    private val disk = Executors.newSingleThreadExecutor()

    @Volatile
    private var phase = Phase.SHUT

    /** The script gave the cluster back although guidance goes on. */
    @Volatile
    private var lost = false

    @Volatile
    private var nextTryUp = 0L

    @Volatile
    private var failures = 0

    /** When the card was lost. Three times in ten minutes, and the cluster is left alone until the app starts anew. */
    private val losses = ArrayList<Long>()
    private var givenUp = false
    private var shutTries = 0
    private var installed: Boolean? = null
    private var sent: ClusterCard? = null
    private var sentUp = 0L
    private var tickUp = 0L
    private var beating: Context? = null

    /** What the cluster was switched to last: projection for the map, or the card. */
    private var asMap = false

    /** When the map was last there, or the display for it was asked for. */
    private var mapUp = 0L

    private val _noMap = MutableStateFlow(false)

    /** The display for the map did not come. The card is used instead until the setting is touched or the app starts anew. */
    val noMap: StateFlow<Boolean> = _noMap.asStateFlow()

    fun tryMapAgain() {
        _noMap.value = false
        failures = 0
    }

    private val main = Handler(Looper.getMainLooper())

    /** From the main thread, and only while guidance is being looked after: a hang of either stops it. */
    private val beats = object : Runnable {
        override fun run() {
            val c = beating ?: return
            val up = SystemClock.elapsedRealtime()
            if (up - tickUp < TICK_LATE_MS) beat(c, up.toString())
            main.postDelayed(this, BEAT_MS)
        }
    }

    fun available(c: Context): Boolean = installed ?: try {
        c.packageManager.getPackageInfo(SERVICE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }.also { installed = it }

    private fun memory(c: Context) = c.getSharedPreferences("cluster", Context.MODE_PRIVATE)

    private fun beatFile(c: Context): File? = c.getExternalFilesDir("cluster")?.let { File(it, "beat") }

    /** Called twice a second. */
    fun tick(context: Context) {
        val c = context.applicationContext
        if (!available(c)) return
        val up = SystemClock.elapsedRealtime()
        tickUp = up
        val s = Navigator.state.value
        // The map stays until the cluster shows something else, so that no black hole is seen.
        if (phase == Phase.SHUT) ClusterMap.hide()
        val prefs = Prefs(c)
        val map = prefs.clusterMap && !_noMap.value
        if (s.stops.isEmpty() && !(map && prefs.clusterAlways)) failures = 0
        // A change of the route, when there is none for a moment, does not take the card away.
        val guiding = s.stops.isNotEmpty() && (s.progress != null || phase != Phase.SHUT) ||
            map && prefs.clusterAlways && RecorderState.live.value.lat != null
        val allowed = EngineControl.adb.value == AdbState.ALLOWED
        if (guiding && allowed && prefs.clusterCard && failures < 3 && !givenUp && (phase == Phase.SHUT || asMap == map)) {
            if (lost) {
                lost = false
                losses.removeAll { up - it > 600_000 }
                losses.add(up)
                givenUp = losses.size >= 3
                rest()
                phase = Phase.SHUT
                nextTryUp = up + 10_000
                return
            }
            if (!map) {
                val turkish = LocaleHelper.resolve(prefs.language).language == "tr"
                val card = ClusterCard.of(s.progress, System.currentTimeMillis(), TimeZone.getDefault(), turkish)
                if (card != sent && up - sentUp >= 1_000 || up - sentUp >= 3_000) {
                    show(c, card)
                    sent = card
                    sentUp = up
                }
            } else if (phase != Phase.SHUT) {
                if (ClusterMap.show(c)) mapUp = up
                if (up - mapUp > DISPLAY_LATE_MS) {
                    _noMap.value = true
                    return
                }
            }
            if (phase == Phase.SHUT && up >= nextTryUp) {
                phase = Phase.OPENING
                shutTries = 0
                asMap = map
                mapUp = up
                memory(c).edit().putBoolean("open", true).apply()
                beating = c
                main.removeCallbacks(beats)
                beats.run()
                adb.execute { open(c, map) }
            }
            return
        }
        // Also what an app that was ended in the middle of guidance left behind.
        val left = phase == Phase.SHUT && allowed && up >= nextTryUp && shutTries < 5 && memory(c).getBoolean("open", false)
        if (phase == Phase.OPEN || left) {
            phase = Phase.SHUTTING
            shutTries++
            sent = null
            sentUp = 0
            lost = false
            rest()
            end(c)
            beat(c, OFF)
            adb.execute { shut(c) }
        }
    }

    private fun rest() {
        beating = null
        main.removeCallbacks(beats)
    }

    private fun base(type: Int) = Intent("AUTONAVI_STANDARD_BROADCAST_SEND").setPackage(SERVICE)
        .putExtra("KEY_TYPE", type).putExtra("IS_BYD_MAP", true).putExtra("IS_BYD_BAIDU_MAP", false)

    private fun show(c: Context, k: ClusterCard) = send(
        c,
        base(10001).putExtra("TYPE", 0).putExtra("EXTRA_STATE", 0).putExtra("EXTRA_IS_FOREGROUND", 0)
            // Spelled like this by BYD.
            .putExtra("NEW_ICON", k.icon).putExtra("ROUNG_ABOUT_NUM", k.exit).putExtra("NEXT_ROAD_NAME", k.road)
            .putExtra("SEG_REMAIN_DIS", k.distanceM).putExtra("SEG_REMAIN_DIS_AUTO", k.distance)
            .putExtra("ROUTE_REMAIN_DIS", k.remainingM).putExtra("ROUTE_REMAIN_DIS_AUTO", k.remaining)
            .putExtra("ROUTE_REMAIN_TIME", k.remainingS).putExtra("ROUTE_REMAIN_TIME_AUTO", k.time).putExtra("ETA_TEXT", k.arrival),
    )

    private fun end(c: Context) = send(
        c,
        base(10019).putExtra("EXTRA_STATE", 9).putExtra("EXTRA_IS_FOREGROUND", 1).putExtra("NEW_ICON", -1)
            .putExtra("SEG_REMAIN_DIS", -1).putExtra("NEXT_ROAD_NAME", "").putExtra("ROUTE_REMAIN_DIS", -1).putExtra("ROUTE_REMAIN_TIME", -1),
    )

    private fun send(c: Context, i: Intent) {
        try {
            c.sendBroadcast(i)
        } catch (_: RuntimeException) {
            // Guidance on the main screen does not depend on it.
        }
    }

    private fun beat(c: Context, text: String) = disk.execute {
        try {
            val f = beatFile(c) ?: return@execute
            f.writeText(text + "\n")
            if (text != OFF && phase == Phase.OPEN && File(f.path + ".shut").exists()) lost = true
        } catch (_: IOException) {
            // The script then sees no change and brings the normal view back.
        }
    }

    private fun open(c: Context, map: Boolean) {
        try {
            val f = beatFile(c) ?: throw IOException("no shared storage")
            val script = Base64.getEncoder().encodeToString(SCRIPT.toByteArray())
            val said = EngineControl.shell(
                c,
                "mkdir -p $DIR && chmod 700 $DIR; echo $script | base64 -d > $DIR/cluster.sh; $KILL; rm -f '${f.path}.shut' $DIR/cluster.pid; trap '' HUP; " +
                    "nohup setsid sh $DIR/cluster.sh '${f.path}' ${if (map) "map" else "card"} >/dev/null 2>&1 </dev/null & " +
                    "for i in 1 2 3 4 5; do sleep 1; [ -s $DIR/cluster.pid ] && break; done; kill -0 \$(cat $DIR/cluster.pid) 2>/dev/null && echo btt-runs",
            )
            if ("btt-runs" !in said) throw IOException("the script does not run")
            phase = Phase.OPEN
        } catch (_: IOException) {
            failures++
            nextTryUp = SystemClock.elapsedRealtime() + 30_000
            phase = Phase.SHUT
        }
    }

    /** The script does the same by itself. This is for when it is no longer there. */
    private fun shut(c: Context) {
        try {
            val said = EngineControl.shell(c, "sleep 2; $KILL; ${call(18)}")
            if ("00000000" !in said) throw IOException(said)
            memory(c).edit().putBoolean("open", false).apply()
            nextTryUp = 0
        } catch (_: IOException) {
            nextTryUp = SystemClock.elapsedRealtime() + 10_000
        }
        phase = Phase.SHUT
    }

    private fun call(mode: Int) = "service call AutoContainer 2 i32 1000 i32 $mode s16 \"\""

    private const val SERVICE = "com.example.amapservice"
    private const val OFF = "off"
    private const val BEAT_MS = 500L
    private const val TICK_LATE_MS = 4_000L
    private const val DIR = "/data/local/tmp/btt"
    private const val KILL = "n=\$(cat $DIR/cluster.pid 2>/dev/null); if [ -n \"\$n\" ] && grep -q cluster.sh /proc/\$n/cmdline 2>/dev/null; then kill \$n; fi"

    /** The display came after about two seconds in the car, and after that the script needs three more. */
    private const val DISPLAY_LATE_MS = 20_000L

    /**
     * 39 is the card, 18 the normal view. 16 is projection, and 35 after it makes the display for it; in
     * this order and with this pause it worked in the car.
     */
    private val SCRIPT = """
        echo ${'$'}${'$'} > $DIR/cluster.pid
        if [ "${'$'}2" = map ]; then
          ${call(16)}
          sleep 3
          ${call(35)}
        else
          ${call(39)}
        fi
        L=
        N=0
        while [ ${'$'}N -lt 5 ]; do
          sleep 0.5
          X=
          { read X < "${'$'}1"; } 2>/dev/null
          [ "${'$'}X" = $OFF ] && break
          if [ -n "${'$'}X" ] && [ "${'$'}X" != "${'$'}L" ]; then
            L=${'$'}X
            N=0
          else
            N=${'$'}((N + 1))
          fi
        done
        am broadcast -a AUTONAVI_STANDARD_BROADCAST_SEND -p $SERVICE --ei KEY_TYPE 10019 --ez IS_BYD_MAP true --ei EXTRA_STATE 9 --ei EXTRA_IS_FOREGROUND 1 --ei NEW_ICON -1 --ei SEG_REMAIN_DIS -1 --es NEXT_ROAD_NAME "" --ei ROUTE_REMAIN_DIS -1 --ei ROUTE_REMAIN_TIME -1 &
        ${call(18)}
        wait
        ${call(18)}
        echo shut > "${'$'}1.shut"
    """.trimIndent() + "\n"
}
