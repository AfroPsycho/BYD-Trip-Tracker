// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer

/** One packed picture or a bit of sound. [ptsUs] is the uptime clock. */
class Packet(val data: ByteArray, val ptsUs: Long, val key: Boolean, val sound: Boolean)

/** An MP4 file being written. Begins with the first key picture it is given. */
class Mp4Writer(val file: File, video: MediaFormat, sound: MediaFormat?) {
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val videoTrack = muxer.addTrack(video)
    private val soundTrack = sound?.let { muxer.addTrack(it) } ?: -1
    private val info = MediaCodec.BufferInfo()
    private var lastVideo = -1L
    private var lastSound = -1L

    /** On the uptime clock, in microseconds; -1 before the first picture. */
    var firstUs = -1L
        private set
    val lastUs: Long get() = if (firstUs < 0) -1 else firstUs + lastVideo

    init {
        muxer.start()
    }

    fun write(p: Packet) {
        if (firstUs < 0) {
            if (p.sound || !p.key) return
            firstUs = p.ptsUs
        }
        val at = p.ptsUs - firstUs
        if (p.sound) {
            if (soundTrack < 0 || at < 0 || at <= lastSound) return
            lastSound = at
        } else {
            if (at <= lastVideo) return
            lastVideo = at
        }
        info.set(0, p.data.size, at, if (p.key && !p.sound) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        muxer.writeSampleData(if (p.sound) soundTrack else videoTrack, ByteBuffer.wrap(p.data), info)
    }

    /** True when there is something worth keeping in the file. */
    fun close(): Boolean {
        val ok = try {
            muxer.stop()
            lastVideo > 0
        } catch (_: RuntimeException) {
            false
        }
        try {
            muxer.release()
        } catch (_: RuntimeException) {
        }
        return ok
    }
}

/** The last seconds, in memory only. */
class PacketRing(private val keepUs: Long) {
    private val all = ArrayDeque<Packet>()

    fun add(p: Packet) {
        all.addLast(p)
        // Whole groups of pictures go, so that what is left begins with a key picture.
        while (true) {
            val second = all.indexOfNext { it.key && !it.sound }
            if (second < 0 || p.ptsUs - all[second].ptsUs < keepUs) return
            repeat(second) { all.removeFirst() }
        }
    }

    private inline fun ArrayDeque<Packet>.indexOfNext(test: (Packet) -> Boolean): Int {
        for (i in 1 until size) if (test(this[i])) return i
        return -1
    }

    fun packets(): List<Packet> = all.toList()

    fun clear() = all.clear()
}

/** Packs pictures, and sound when wanted. Everything comes out at [onPacket], one at a time. */
class AvEncoder(
    fine: Boolean,
    sound: Boolean,
    /** Of the usual number of bits. A parked car's picture hardly changes, and its clips go out by phone. */
    private val share: Double = 1.0,
    private val onPacket: (Packet) -> Unit,
) {
    val width: Int
    val height: Int
    private val video: MediaCodec
    val surface: Surface
    private var audio: MediaCodec? = null
    private var mic: AudioRecord? = null
    private val threads = ArrayList<Thread>()

    @Volatile
    private var running = true

    @Volatile
    var videoFormat: MediaFormat? = null
        private set

    @Volatile
    var soundFormat: MediaFormat? = null
        private set

    private val madeUp = SystemClock.elapsedRealtime()

    /** Whether the files can begin. Sound that does not come is not waited for. */
    val ready: Boolean get() = videoFormat != null && (audio == null || soundFormat != null || SystemClock.elapsedRealtime() - madeUp > 3_000)

    @Volatile
    var error = ""
        private set

    init {
        val (w, h, rate) = choose(fine)
        width = w
        height = h
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (rate * share).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, Grabber.FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        video.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = video.createInputSurface()
        video.start()
        if (sound) startSound()
        threads.add(Thread({ drain(video, false) }, "video-out").apply { start() })
    }

    private fun choose(fine: Boolean): Triple<Int, Int, Int> {
        val wanted = (if (fine) listOf(Triple(2560, 1920, 8_000_000)) else emptyList()) +
            listOf(Triple(1920, 1440, 4_000_000), Triple(1280, 960, 2_500_000))
        val c = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
            .mapNotNull { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }
        return wanted.firstOrNull { (w, h, _) -> c.any { it.areSizeAndRateSupported(w, h, Grabber.FPS.toDouble()) } } ?: wanted.last()
    }

    /** Without a microphone, or without permission, there is just no sound. */
    @SuppressLint("MissingPermission")
    private fun startSound() {
        var m: AudioRecord? = null
        try {
            val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            m = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least * 4, RATE))
            check(m.state == AudioRecord.STATE_INITIALIZED) { "no microphone" }
            m.startRecording()
            val a = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            a.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            a.start()
            mic = m
            audio = a
            threads.add(Thread({ listen(m, a) }, "sound-in").apply { start() })
            threads.add(Thread({ drain(a, true) }, "sound-out").apply { start() })
        } catch (e: Exception) {
            error = "sound: ${e.message}"
            m?.release()
        }
    }

    private fun listen(m: AudioRecord, a: MediaCodec) {
        val pcm = ByteArray(2048)
        var startUs = -1L
        var samples = 0L
        try {
            while (running) {
                val n = m.read(pcm, 0, pcm.size)
                if (n <= 0) break
                if (startUs < 0) startUs = SystemClock.elapsedRealtimeNanos() / 1000 - n / 2 * 1_000_000L / RATE
                val i = a.dequeueInputBuffer(100_000)
                val at = startUs + samples * 1_000_000 / RATE
                samples += n / 2
                if (i < 0) continue
                a.getInputBuffer(i)?.put(pcm, 0, n)
                a.queueInputBuffer(i, 0, n, at, 0)
            }
        } catch (_: IllegalStateException) {
        }
    }

    private fun drain(c: MediaCodec, sound: Boolean) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val i = c.dequeueOutputBuffer(info, 100_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (sound) soundFormat = c.outputFormat else videoFormat = c.outputFormat
                }
                if (i < 0) continue
                val b = c.getOutputBuffer(i)
                if (b != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val data = ByteArray(info.size)
                    b.position(info.offset)
                    b.get(data)
                    onPacket(Packet(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, sound))
                }
                c.releaseOutputBuffer(i, false)
            }
        } catch (e: IllegalStateException) {
            if (running) error = "encoder: ${e.message}"
        }
    }

    /** The grabber must have let go of [surface] before. */
    fun close() {
        running = false
        for (t in threads) t.join(1_000)
        for (c in listOfNotNull(video, audio)) {
            try {
                c.stop()
            } catch (_: IllegalStateException) {
            }
            c.release()
        }
        surface.release()
        try {
            mic?.stop()
        } catch (_: IllegalStateException) {
        }
        mic?.release()
    }

    private companion object {
        const val RATE = 44_100
    }
}
