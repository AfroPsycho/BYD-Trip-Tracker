// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.ExportPlan
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

sealed class ExportState {
    object Idle : ExportState()
    data class Running(val percent: Int) : ExportState()
    /** [skipped] is how many recordings could not be read and are missing in the result. */
    data class Done(val place: String, val skipped: Int = 0) : ExportState()
    data class Failed(val why: Why, val detail: String = "") : ExportState()

    enum class Why { CANCELLED, MOVING, STORAGE, OTHER }
}

/**
 * Makes one MP4 of a part of a trip: one camera or all four, straightened, with a small map, the street, the speed and the time on top.
 * The recordings are only read. Works only while the car stands in P, and ends by itself when it no longer does.
 */
object VideoExport {
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false

    private class Stop(val why: ExportState.Why) : Exception()

    /** What the export is likely to take, in bytes. */
    fun size(plan: ExportPlan, camera: Int): Long = plan.lengthMs * (rate(camera) / 8) / 1_000 * 5 / 4

    private fun rate(camera: Int) = if (camera == 0) 9_000_000 else 5_000_000

    /** Neither the format nor the usual file system of USB disks goes beyond 4 GB. */
    const val LARGEST = 3_900_000_000L

    fun parked(): Boolean = RecorderState.live.value.let { if (it.gear != null) it.gear == "P" else it.speedKmh < 1 }

    fun cancel() {
        cancelled = true
    }

    fun fail(why: String) {
        if (_state.value !is ExportState.Running) _state.value = ExportState.Failed(ExportState.Why.OTHER, why)
    }

    /** One camera is a quarter of the picture. */
    private fun side(of: Int, camera: Int) = of / (if (camera == 0) 1 else 2) / 16 * 16

    /** How wide the finished video will be. */
    fun width(files: VideoFiles, plan: ExportPlan, camera: Int): Int = side(readable(files, plan).second.first, camera)

    /** [camera] 0 is all four; [sticker] is null for the bare picture. */
    fun start(context: Context, files: VideoFiles, plan: ExportPlan, camera: Int, target: ExportTarget, name: String, sticker: TripSticker?) = run(context) { c ->
        val (good, size) = readable(files, plan)
        save(c, target, name, size(good, camera)) { work(files, good, size, camera, sticker, it) }
        ExportState.Done(target.placeOf(name), plan.pieces.size - good.pieces.size)
    }

    /** One at a time. */
    @Synchronized
    private fun run(context: Context, job: (Context) -> ExportState.Done) {
        if (_state.value is ExportState.Running) return
        cancelled = false
        _state.value = ExportState.Running(0)
        val c = context.applicationContext
        thread(name = "export") {
            _state.value = try {
                job(c)
            } catch (e: Stop) {
                ExportState.Failed(e.why)
            } catch (e: Throwable) {
                ExportState.Failed(ExportState.Why.OTHER, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun save(c: Context, target: ExportTarget, name: String, bytes: Long, work: (MediaMuxer) -> Unit) =
        target.write(c, name, bytes, { throw Stop(ExportState.Why.STORAGE) }) {
            val m = MediaMuxer(it, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                work(m)
            } finally {
                try {
                    m.release()
                } catch (_: RuntimeException) {
                }
            }
        }

    /** Copies recordings as they are, all four cameras, with sound if they have it. */
    fun copy(context: Context, files: VideoFiles, clips: List<Clip>, target: ExportTarget) = run(context) { c ->
        val all = clips.map { it to files.file(it) }.filter { it.second.exists() }
        if (all.isEmpty()) throw IOException("no video")
        val total = all.sumOf { it.second.length() }.coerceAtLeast(1)
        val names = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        var done = 0L
        var last = ""
        for ((clip, f) in all) {
            last = "BYD_" + names.format(Date(clip.startMs)) + ".mp4"
            // Room for all that is left, so that it does not stop half way.
            target.write(c, last, total - done, { throw Stop(ExportState.Why.STORAGE) }) { fd ->
                val out = FileOutputStream(fd)
                f.inputStream().use { from ->
                    val b = ByteArray(1 shl 20)
                    while (true) {
                        check()
                        val n = from.read(b)
                        if (n < 0) break
                        out.write(b, 0, n)
                        done += n
                        _state.value = ExportState.Running((100 * done / total).toInt().coerceIn(0, 99))
                    }
                }
            }
        }
        ExportState.Done(target.placeOf(if (all.size == 1) last else "") + if (all.size == 1) "" else "(${all.size})")
    }

    private fun check() {
        if (cancelled) throw Stop(ExportState.Why.CANCELLED)
        if (!parked()) throw Stop(ExportState.Why.MOVING)
    }

    private fun work(files: VideoFiles, plan: ExportPlan, size: Pair<Int, Int>, camera: Int, sticker: TripSticker?, muxer: MediaMuxer) {
        val w = side(size.first, camera)
        val h = side(size.second, camera)
        Packer(w, h, rate(camera), muxer).use { out ->
            Stage(out.surface, w, h, camera, sticker).use { stage ->
                var doneMs = 0L
                for (p in plan.pieces) {
                    play(files.file(p.clip), p, stage) { inPieceUs ->
                        check()
                        stage.draw(p.axisMs + inPieceUs / 1000.0, (doneMs * 1_000 + inPieceUs) * 1_000)
                        out.drain(false)
                        _state.value = ExportState.Running((100 * (doneMs + inPieceUs / 1_000) / plan.lengthMs.coerceAtLeast(1)).toInt().coerceIn(0, 99))
                    }
                    doneMs += p.lengthMs
                }
                out.drain(true)
            }
        }
    }

    /** [plan] without the recordings that cannot be opened, and the size of the first picture. Fails when none can. */
    private fun readable(files: VideoFiles, plan: ExportPlan): Pair<ExportPlan, Pair<Int, Int>> {
        var size: Pair<Int, Int>? = null
        var why: Exception? = null
        val good = plan.pieces.filter { p ->
            try {
                val s = sizeOf(files.file(p.clip))
                if (size == null) size = s
                true
            } catch (e: IOException) {
                why = e
                false
            } catch (e: RuntimeException) {
                why = e
                false
            }
        }
        return ExportPlan(good, plan.fromAxis, plan.toAxis) to (size ?: throw why ?: IOException("no video"))
    }

    private fun track(x: MediaExtractor): Int =
        (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IOException("no video in the file")

    private fun sizeOf(f: File): Pair<Int, Int> {
        val x = MediaExtractor()
        try {
            x.setDataSource(f.path)
            val m = x.getTrackFormat(track(x))
            return m.getInteger(MediaFormat.KEY_WIDTH) to m.getInteger(MediaFormat.KEY_HEIGHT)
        } finally {
            x.release()
        }
    }

    /** Unpacks [p] of [f] picture by picture onto the stage. [onPicture] gets the time since the piece began. */
    private fun play(f: File, p: ExportPlan.Piece, stage: Stage, onPicture: (Long) -> Unit) {
        val x = MediaExtractor()
        var d: MediaCodec? = null
        try {
            x.setDataSource(f.path)
            val t = track(x)
            x.selectTrack(t)
            val format = x.getTrackFormat(t)
            val fromUs = p.fromMs * 1_000
            val toUs = p.toMs * 1_000
            x.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            d = c
            c.configure(format, stage.input, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var fed = false
            var idle = 0
            while (true) {
                if (!fed) {
                    val i = c.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = x.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0 || x.sampleTime >= toUs) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            c.queueInputBuffer(i, 0, n, x.sampleTime, 0)
                            x.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o < 0) {
                    check()
                    if (++idle > 1_000) throw IOException("the video does not go on")
                    continue
                }
                idle = 0
                val show = info.size > 0 && info.presentationTimeUs in fromUs until toUs
                c.releaseOutputBuffer(o, show)
                if (show) {
                    stage.await()
                    onPicture(info.presentationTimeUs - fromUs)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        } finally {
            try {
                d?.stop()
            } catch (_: IllegalStateException) {
            }
            d?.release()
            x.release()
        }
    }

    /** Packs what is drawn on [surface] into the file. */
    private class Packer(w: Int, h: Int, rate: Int, private val muxer: MediaMuxer) : AutoCloseable {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val surface: Surface
        private val info = MediaCodec.BufferInfo()
        private var track = -1

        init {
            codec.configure(
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, rate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, Grabber.FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            surface = codec.createInputSurface()
            codec.start()
        }

        fun drain(end: Boolean) {
            if (end) codec.signalEndOfInputStream()
            var idle = 0
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    continue
                }
                if (i < 0) {
                    if (!end) return
                    if (++idle > 500) throw IOException("the encoder does not finish")
                    continue
                }
                idle = 0
                val b = codec.getOutputBuffer(i)
                if (b != null && info.size > 0 && track >= 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) muxer.writeSampleData(track, b, info)
                codec.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    muxer.stop()
                    return
                }
            }
        }

        override fun close() {
            try {
                codec.stop()
            } catch (_: IllegalStateException) {
            }
            codec.release()
            surface.release()
        }
    }

    /** Where the pictures are put together. All of it on the thread of the export. */
    private class Stage(target: Surface, private val w: Int, private val h: Int, private val camera: Int, private val sticker: TripSticker?) : AutoCloseable {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val out: EGLSurface
        private val lens: LensProgram
        private val stickers: StickerProgram?
        private val texture: SurfaceTexture
        private val arrivals = HandlerThread("export-in").apply { start() }
        private val arrived = Semaphore(0)
        private val matrix = FloatArray(16)
        private var pictures = 0
        val input: Surface

        init {
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "no EGL" }
            val configs = arrayOfNulls<EGLConfig>(1)
            EGL14.eglChooseConfig(
                display,
                intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
                ),
                0, configs, 0, 1, IntArray(1), 0,
            )
            val config = configs[0] ?: throw IllegalStateException("no EGL config")
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            out = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, out, out, context)) { "no GL" }
            lens = LensProgram()
            stickers = if (sticker != null) StickerProgram() else null
            texture = SurfaceTexture(lens.texture)
            texture.setOnFrameAvailableListener({ arrived.release() }, Handler(arrivals.looper))
            input = Surface(texture)
        }

        /** Waits for the picture that the decoder was just told to show. */
        fun await() {
            if (!arrived.tryAcquire(3, TimeUnit.SECONDS)) throw IOException("the picture does not come")
            texture.updateTexImage()
            texture.getTransformMatrix(matrix)
        }

        fun draw(axisMs: Double, atNs: Long) {
            lens.draw(w, h, matrix, camera, true)
            val s = sticker
            if (s != null && stickers != null) {
                // Five times a second is enough for the small map.
                if (pictures++ % 3 == 0) stickers.put(s.at(axisMs))
                val margin = w / 50
                stickers.draw(margin, margin, s.width, s.height)
            }
            EGLExt.eglPresentationTimeANDROID(display, out, atNs)
            if (!EGL14.eglSwapBuffers(display, out)) throw IOException("the encoder takes no picture")
        }

        override fun close() {
            input.release()
            texture.release()
            arrivals.quitSafely()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, out)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

}

/** The small picture in the corner of an exported video. */
interface TripSticker {
    val width: Int
    val height: Int

    /** The same picture every time, drawn for another moment of the trip. */
    fun at(axisMs: Double): android.graphics.Bitmap
}
