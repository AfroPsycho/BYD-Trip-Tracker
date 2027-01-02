// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.adb.AdbClient
import io.github.afropsycho.bydtriptracker.core.adb.NotAllowed
import io.github.afropsycho.bydtriptracker.nav.BotLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

enum class AdbState {
    /** Nobody asked yet. */
    UNASKED,
    ASKING, ALLOWED,

    /** The person said no, or the question went unanswered. */
    REFUSED,

    /** ADB is switched off on the head unit. */
    OFF,
}

/** The app's side: decides which engine runs, starts it, and gives it its settings. */
object EngineControl {
    private val _adb = MutableStateFlow(AdbState.UNASKED)
    val adb: StateFlow<AdbState> = _adb.asStateFlow()

    /** The last error of starting over ADB, for showing. */
    private val _trouble = MutableStateFlow("")
    val trouble: StateFlow<String> = _trouble.asStateFlow()

    private var nextTryUp = 0L
    private var tries = 0
    private var adbFailures = 0
    private var adbAgainUp = 0L
    private var adbAgain = 0
    private val starts = ArrayList<Long>()
    private var loaded = false

    fun boot(c: Context): Int = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** Null while the shared storage is not there. */
    fun root(c: Context): File? = (c.applicationContext ?: c).getExternalFilesDir("video")

    fun files(c: Context): VideoFiles? = root(c)?.let { VideoFiles(it) }

    private fun prefs(c: Context) = (c.applicationContext ?: c).getSharedPreferences("adb", Context.MODE_PRIVATE)

    private fun load(c: Context) {
        if (loaded) return
        loaded = true
        if (prefs(c).getBoolean("allowed", false)) _adb.value = AdbState.ALLOWED
    }

    /** Changes the settings and lets the engine be started right away. */
    @Synchronized
    fun change(c: Context, edit: (EngineConfig) -> EngineConfig) {
        val f = files(c) ?: return
        f.prepare()
        val before = f.readConfig()
        val after = edit(before)
        f.writeConfig(after)
        // Sentry needs the engine over ADB, so it gets another chance.
        if (after.sentry && !before.sentry) {
            adbFailures = 0
            adbAgain = 0
        }
        nextTryUp = 0
        tries = 0
        starts.clear()
    }

    private fun key(c: Context): KeyPair {
        val p = prefs(c)
        val a = p.getString("private", null)
        val b = p.getString("public", null)
        if (a != null && b != null) {
            try {
                val f = KeyFactory.getInstance("RSA")
                val d = Base64.getDecoder()
                return KeyPair(f.generatePublic(X509EncodedKeySpec(d.decode(b))), f.generatePrivate(PKCS8EncodedKeySpec(d.decode(a))))
            } catch (_: Exception) {
                // Unreadable: a new one is made, and the person is asked again.
            }
        }
        val k = AdbClient.newKey()
        val e = Base64.getEncoder()
        p.edit().putString("private", e.encodeToString(k.private.encoded)).putString("public", e.encodeToString(k.public.encoded)).apply()
        return k
    }

    private fun connect(c: Context, ask: Boolean): AdbClient = AdbClient.connect("127.0.0.1", 5555, key(c), "byd-trip-tracker", ask)

    /** Runs [command] in the device's shell, if that is allowed. Blocks. */
    @Throws(IOException::class)
    fun shell(c: Context, command: String): String {
        if (_adb.value != AdbState.ALLOWED) throw IOException("ADB is not allowed")
        return try {
            connect(c, false).use { it.shell(command) }
        } catch (e: NotAllowed) {
            throw IOException(e)
        }
    }

    /** Shows the head unit's own question. Blocks; call it off the main thread, and only while the car stands in P. */
    fun ask(c: Context) {
        load(c)
        _adb.value = AdbState.ASKING
        _adb.value = try {
            connect(c, true).use { it.shell("echo ok") }
            prefs(c).edit().putBoolean("allowed", true).apply()
            nextTryUp = 0
            tries = 0
            adbFailures = 0
            AdbState.ALLOWED
        } catch (_: NotAllowed) {
            AdbState.REFUSED
        } catch (_: java.net.ConnectException) {
            AdbState.OFF
        } catch (_: IOException) {
            AdbState.REFUSED
        }
    }

    /** Called every few seconds by the recording service, off the main thread. */
    @Synchronized
    fun tick(c: Context) {
        load(c)
        val f = files(c) ?: return
        val cfg = f.readConfig()
        // Somebody may just want to look at the live picture.
        if (!cfg.wanted && !f.looking()) return
        val up = SystemClock.elapsedRealtime()
        // Right after a start the head unit can be too busy. Sentry has only the engine over ADB, so it is tried again later.
        if (adbFailures >= 3 && cfg.sentry && adbAgain < 3 && up > adbAgainUp) {
            adbAgain++
            adbFailures = 0
            tries = 0
            nextTryUp = 0
        }
        val host = if (_adb.value == AdbState.ALLOWED && adbFailures < 3) Engine.ADB else Engine.APP
        val lang = if (Prefs(c).language == "en" || Prefs(c).language == "auto" && java.util.Locale.getDefault().language != "tr") "en" else "tr"
        val should = cfg.copy(boot = boot(c), host = host, lang = lang)
        if (should != cfg) f.writeConfig(should)

        val s = f.readStatus()
        val alive = s != null && s.host.isNotEmpty() && s.atUp <= up && up - s.atUp < 12_000
        val (address, token) = BotLink.credentials(c)
        if (alive && s!!.host == host && s.version == BuildConfig.VERSION_CODE && s.link == EngineLink.mark(token)) {
            tries = 0
            if (host == Engine.ADB) {
                adbFailures = 0
                adbAgain = 0
                _trouble.value = ""
            }
            return
        }
        // The other engine ends itself as soon as it reads the settings. Two at once would fight over the cameras.
        if (alive && s!!.host != host) return
        if (up < nextTryUp) return
        if (host == Engine.ADB && tries >= 2) {
            // It was started and never said a word. The engine inside the app takes over.
            adbFailures = 3
            adbAgainUp = up + 600_000
            tries = 0
            nextTryUp = 0
            if (_trouble.value.isEmpty()) _trouble.value = "ADB: the engine does not start"
            return
        }
        starts.removeAll { up - it > 1_800_000 }
        if (starts.size >= 10) {
            // It ends again and again, for example because the cameras bring it down. A change of the settings tries anew.
            _trouble.value = "the engine keeps stopping"
            return
        }
        starts.add(up)
        tries++
        nextTryUp = up + if (host == Engine.ADB) ADB_ANSWER_MS else minOf(30_000L shl minOf(tries - 1, 5), 600_000L)
        if (host == Engine.ADB) {
            try {
                if (alive) {
                    // Of an older version, or with another bot key. It closes its files and ends.
                    f.writeConfig(should.copy(host = "none"))
                    Thread.sleep(5_000)
                    f.writeConfig(f.readConfig().copy(host = host))
                }
                startOverAdb(c, f, address, token)
            } catch (e: NotAllowed) {
                prefs(c).edit().putBoolean("allowed", false).apply()
                _adb.value = AdbState.REFUSED
            } catch (e: IOException) {
                adbFailures++
                _trouble.value = "ADB: ${e.message}"
            }
        } else {
            val i = Intent(c, VideoService::class.java).putExtra(VideoService.ADDRESS, address).putExtra(VideoService.TOKEN, token)
            if (alive) c.stopService(Intent(c, VideoService::class.java)) else ContextCompat.startForegroundService(c, i)
        }
    }

    private fun startOverAdb(c: Context, f: VideoFiles, address: String, token: String) {
        // Both are put into a command line, so they must be what they claim to be.
        val safe = Regex("https://[A-Za-z0-9.:-]+").matches(address) && Regex("[A-Za-z0-9]+").matches(token)
        connect(c, false).use { a ->
            val script = Base64.getEncoder().encodeToString(SCRIPT.toByteArray())
            a.shell("mkdir -p $DIR && chmod 700 $DIR")
            script.chunked(2_000).forEachIndexed { i, part -> a.shell("echo $part ${if (i == 0) ">" else ">>"} $DIR/run.b64") }
            a.shell("base64 -d $DIR/run.b64 > $DIR/run.sh")
            // Ends an engine of an older version of the app.
            a.shell("for p in script engine; do n=\$(cat $DIR/\$p.pid 2>/dev/null); if [ -n \"\$n\" ] && grep -q -e btt -e run.sh /proc/\$n/cmdline 2>/dev/null; then kill \$n; fi; done; sleep 3")
            val env = if (safe) "BTT_BOT=$address BTT_BOT_TOKEN=$token " else ""
            // The shell's end takes along whatever has not yet cut itself loose: it waits until the script says it runs.
            val start = "rm -f $DIR/script.pid; trap '' HUP; ${env}nohup setsid sh $DIR/run.sh '${f.root.path}' >/dev/null 2>&1 </dev/null & " +
                "for i in 1 2 3 4 5; do sleep 1; [ -s $DIR/script.pid ] && break; done; sleep 1; kill -0 \$(cat $DIR/script.pid) 2>/dev/null && echo btt-runs"
            if ("btt-runs" !in a.shell(start) && "btt-runs" !in a.shell(start)) throw IOException("the start script does not run")
        }
    }

    /** Time for the engine to say its first word. It gives up on the system after 15 s by itself. */
    private const val ADB_ANSWER_MS = 25_000L

    private const val DIR = "/data/local/tmp/btt"

    /** Keeps the engine running. An engine that ends by itself, because it is not wanted, is left alone. */
    private val SCRIPT = """
        D=$DIR
        echo ${'$'}${'$'} > ${'$'}D/script.pid
        N=0
        while true; do
          A=${'$'}(pm path ${BuildConfig.APPLICATION_ID} | head -n 1)
          A=${'$'}{A#package:}
          if [ -z "${'$'}A" ]; then
            N=${'$'}((N + 1))
            [ ${'$'}N -gt 10 ] && exit 0
            sleep 30
            continue
          fi
          B=${'$'}(date +%s)
          CLASSPATH="${'$'}A" app_process /system/bin --nice-name=btt_engine ${SentryMain::class.java.name} "${'$'}1" > ${'$'}D/out.log 2>&1 &
          E=${'$'}!
          echo ${'$'}E > ${'$'}D/engine.pid
          wait ${'$'}E
          R=${'$'}?
          [ ${'$'}R -eq 0 ] && exit 0
          [ ${'$'}((${'$'}(date +%s) - B)) -gt 300 ] && N=0
          N=${'$'}((N + 1))
          [ ${'$'}N -gt 20 ] && exit 1
          sleep ${'$'}((N * 5))
        done
    """.trimIndent() + "\n"
}
