// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.nav.Spoken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The voices inside the app: "fettah" and "kristin" of Piper. */
enum class SpokenLanguage(val model: String, val tokens: String, val hello: String) {
    TURKISH("voice-tr/tr_TR-fettah-medium.onnx", "voice-tr/tokens.txt", "Merhaba."),
    ENGLISH("voice-en/en_US-kristin-medium.onnx", "voice-en/tokens.txt", "Hello."),
}

/**
 * A voice that comes with the app, run by sherpa-onnx. It
 * needs neither internet nor a speech engine on the head unit. Sentences are made piece by piece on
 * one thread and played on another, so the first piece is heard while the next is being made.
 */
class BuiltInSpeech(
    private val context: Context,
    private val language: SpokenLanguage,
    private val attributes: AudioAttributes,
    /** Called on the main thread: whether the voice could be started. */
    onStarted: (Boolean) -> Unit,
    /** Called on the main thread when the last sentence has been played to its end. */
    private val onFinished: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    /** The number of the sentence that may be heard; a new one or silence moves it on. */
    private val current = AtomicInteger()
    private var closed = false

    init {
        main.removeCallbacks(letGo)
        users++
        maker.execute {
            val ok = load(context.applicationContext, language)
            main.post { if (!closed) onStarted(ok) }
        }
    }

    /** Makes a sentence before it is needed. */
    fun prepare(s: Spoken) {
        maker.execute { for (p in s.parts) make(p) }
    }

    fun say(s: Spoken) {
        val id = current.incrementAndGet()
        val asked = SystemClock.elapsedRealtime()
        val ready = LinkedBlockingQueue<ShortArray>()
        maker.execute {
            for (p in s.parts) {
                if (id != current.get()) break
                make(p)?.let { ready.add(it) }
            }
            ready.add(END)
        }
        player.execute {
            try {
                play(id, asked, ready)
            } catch (_: Exception) {
                // No sound output right now; guidance goes on in writing.
            }
            main.post { if (id == current.get()) onFinished() }
        }
    }

    fun silence() {
        current.incrementAndGet()
    }

    fun close() {
        if (closed) return
        silence()
        closed = true
        users--
        // The voice takes a lot of memory, but another route often follows soon.
        if (users == 0) main.postDelayed(letGo, KEEP_MS)
    }

    private fun play(id: Int, asked: Long, ready: LinkedBlockingQueue<ShortArray>) {
        val rate = sampleRate
        if (rate == 0) return
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(least, rate / 5 * 2))
            .build()
        try {
            var written = 0
            while (id == current.get()) {
                val piece = ready.poll(200, TimeUnit.MILLISECONDS) ?: continue
                if (piece === END) break
                if (written == 0) {
                    track.play()
                    _startedAfterMs.value = SystemClock.elapsedRealtime() - asked
                }
                var at = 0
                // In small steps, so that a newer sentence does not have to wait for this one.
                while (at < piece.size && id == current.get()) {
                    val n = track.write(piece, at, minOf(rate / 10, piece.size - at))
                    if (n <= 0) return
                    at += n
                    written += n
                }
            }
            if (written == 0) return
            if (id != current.get()) {
                track.pause()
                track.flush()
                return
            }
            track.stop()
            val until = SystemClock.elapsedRealtime() + 2_000
            while (id == current.get() && track.playbackHeadPosition < written && SystemClock.elapsedRealtime() < until) {
                Thread.sleep(20)
            }
        } finally {
            track.release()
        }
    }

    companion object {
        private val maker = Executors.newSingleThreadExecutor()
        private val player = Executors.newSingleThreadExecutor()
        private val END = ShortArray(0)

        private const val KEEP_MS = 180_000L
        private const val MAX_KEPT = 24
        private const val DIR = "voice-tr"

        /** Main thread only. */
        private var users = 0
        private val letGo = Runnable {
            if (users == 0) {
                maker.execute {
                    engine?.release()
                    engine = null
                    loaded = null
                }
            }
        }

        /** Used on the maker's thread only. */
        private var engine: OfflineTts? = null
        private var loaded: SpokenLanguage? = null
        private val kept = object : LinkedHashMap<String, ShortArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShortArray>?): Boolean = size > MAX_KEPT
        }

        @Volatile
        private var sampleRate = 0

        private val _startedAfterMs = MutableStateFlow<Long?>(null)

        /** From asking for the last sentence until its sound began. */
        val startedAfterMs: StateFlow<Long?> = _startedAfterMs.asStateFlow()

        private fun load(context: Context, language: SpokenLanguage): Boolean {
            if (engine != null && loaded == language) return true
            return try {
                engine?.release()
                engine = null
                kept.clear()
                val config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = language.model,
                            tokens = language.tokens,
                            dataDir = unpackRules(context).absolutePath,
                        ),
                        numThreads = 2,
                    ),
                )
                val e = OfflineTts(context.assets, config)
                sampleRate = e.sampleRate()
                engine = e
                loaded = language
                // The first sentence is always slow; better now than at a turn.
                e.generate(language.hello, 0, 1f)
                true
            } catch (_: Throwable) {
                // Also when the native library does not load on this device.
                false
            }
        }

        private fun make(text: String): ShortArray? {
            kept[text]?.let { return it }
            val e = engine ?: return null
            val samples = try {
                e.generate(text, 0, 1f).samples
            } catch (_: Exception) {
                return null
            }
            if (samples.isEmpty()) return null
            val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
            kept[text] = pcm
            return pcm
        }

        /** The pronunciation rules are read as plain files, so they are copied out of the app once per version. */
        private fun unpackRules(context: Context): File {
            val dir = File(context.noBackupFilesDir, "espeak-ng-data")
            val mark = File(dir, "version")
            val version = BuildConfig.VERSION_CODE.toString()
            if (mark.exists() && mark.readText() == version) return dir
            dir.deleteRecursively()
            copy(context, "$DIR/espeak-ng-data", dir)
            mark.writeText(version)
            return dir
        }

        private fun copy(context: Context, from: String, to: File) {
            val inside = context.assets.list(from) ?: emptyArray()
            if (inside.isEmpty()) {
                context.assets.open(from).use { i -> to.outputStream().use { o -> i.copyTo(o) } }
            } else {
                to.mkdirs()
                for (name in inside) copy(context, "$from/$name", File(to, name))
            }
        }
    }
}
