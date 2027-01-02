// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.view.Surface
import io.github.afropsycho.bydtriptracker.core.video.ExportPlan
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

sealed class ExportState {
    object Idle : ExportState()
    data class Running(val percent: Int) : ExportState()
    data class Done(val name: String) : ExportState()
    data class Failed(val why: Why, val detail: String = "") : ExportState()

    enum class Why { CANCELLED, MOVING, STORAGE, OTHER }
}

/**
 * Makes one MP4 of a part of a trip: one camera, straightened, with a small map, the speed and the time on top.
 * The recordings are only read. Works only while the car stands in P, and ends by itself when it no longer does.
 */
object VideoExport {
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false

    private class Stop(val why: ExportState.Why) : Exception()

    /** What the export is likely to take, in bytes. */
    fun size(plan: ExportPlan): Long = plan.lengthMs * (RATE / 8) / 1_000 * 5 / 4

    fun parked(): Boolean = RecorderState.live.value.let { if (it.gear != null) it.gear == "P" else it.speedKmh < 1 }

    fun cancel() {
        cancelled = true
    }

    fun fail(why: String) {
        if (_state.value !is ExportState.Running) _state.value = ExportState.Failed(ExportState.Why.OTHER, why)
    }

    /** How wide the finished video will be. */
    fun width(files: VideoFiles, plan: ExportPlan): Int = plan.pieces.firstOrNull()?.let { sizeOf(files.file(it.clip)).first / 2 / 16 * 16 } ?: throw IOException("no video")

    /** [sticker] is null for the bare picture. */
    @Synchronized
    fun start(context: Context, files: VideoFiles, plan: ExportPlan, camera: Int, name: String, sticker: TripSticker?) {
        if (_state.value is ExportState.Running) return
        cancelled = false
        _state.value = ExportState.Running(0)
        val c = context.applicationContext
        thread(name = "export") {
            _state.value = try {
                save(c, name, plan) { work(files, plan, camera, sticker, it) }
                ExportState.Done(name)
            } catch (e: Stop) {
                ExportState.Failed(e.why)
            } catch (e: Throwable) {
                ExportState.Failed(ExportState.Why.OTHER, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Into the head unit's own folder for films. Nobody sees the file before it is whole. */
    private fun save(c: Context, name: String, plan: ExportPlan, work: (MediaMuxer) -> Unit) {
        if (Environment.getExternalStorageDirectory().usableSpace < size(plan) + Engine.LITTLE_FREE) throw Stop(ExportState.Why.STORAGE)
        val all = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val r = c.contentResolver
        val uri: Uri = r.insert(all, v) ?: throw IOException("no place for the file")
        try {
            val fd = r.openFileDescriptor(uri, "rw") ?: throw IOException("the file does not open")
            fd.use {
                val m = MediaMuxer(it.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    work(m)
                } finally {
                    try {
                        m.release()
                    } catch (_: RuntimeException) {
                    }
                }
            }
            r.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            r.delete(uri, null, null)
            throw e
        }
    }

    private fun check() {
        if (cancelled) throw Stop(ExportState.Why.CANCELLED)
        if (!parked()) throw Stop(ExportState.Why.MOVING)
    }

    private fun work(files: VideoFiles, plan: ExportPlan, camera: Int, sticker: TripSticker?, muxer: MediaMuxer) {
        val first = plan.pieces.firstOrNull() ?: throw IOException("no video")
        val (fw, fh) = sizeOf(files.file(first.clip))
        // One camera is a quarter of the picture.
        val w = fw / 2 / 16 * 16
        val h = fh / 2 / 16 * 16
        Packer(w, h, muxer).use { out ->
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
    private class Packer(w: Int, h: Int, private val muxer: MediaMuxer) : AutoCloseable {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val surface: Surface
        private val info = MediaCodec.BufferInfo()
        private var track = -1

        init {
            codec.configure(
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, RATE)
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

    const val FOLDER = "BYD Trip Tracker"
    private const val RATE = 5_000_000
}

/** The small picture in the corner of an exported video. */
interface TripSticker {
    val width: Int
    val height: Int

    /** The same picture every time, drawn for another moment of the trip. */
    fun at(axisMs: Double): android.graphics.Bitmap
}
