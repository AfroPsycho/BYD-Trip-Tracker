// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Takes the pictures of the surround view camera and arranges the four views two by two: front and
 * rear above, left and right below. Each picture goes to the encoder; a small grey copy goes to the
 * motion search, and now and then a picture of its own to the screen. Runs on a thread of its own.
 */
class Grabber(
    /** Called on the grabber's thread: a grey picture of [GREY_W] × [GREY_H], about five times a second. */
    private val onGrey: (ByteArray) -> Unit,
) {
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var idle: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoder: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderW = 0
    private var encoderH = 0
    private var program = 0
    private var cameraTexture = 0
    private val buffers = HashMap<String, IntArray>()
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var camera: AvmCamera? = null
    private val matrix = FloatArray(16)
    private var strip = true
    private var lastStamp = Long.MIN_VALUE
    private var lastEncodedNs = 0L
    private var lastGreyMs = 0L
    private var signalled = false
    private var closed = false

    @Volatile
    var wantGrey = false

    /** Pictures since the start, for telling whether the camera really delivers. */
    @Volatile
    var frames = 0L
        private set

    @Volatile
    var lastFrameUp = 0L
        private set

    /** What the camera says about itself. */
    @Volatile
    var size = ""
        private set

    private fun <T> onThread(work: () -> T): T {
        var result: Result<T>? = null
        val done = CountDownLatch(1)
        handler.post {
            result = runCatching(work)
            done.countDown()
        }
        if (!done.await(15, TimeUnit.SECONDS)) throw IllegalStateException("the camera does not answer")
        return result!!.getOrThrow()
    }

    /** Opens the camera. Throws with the reason when it cannot be had. */
    fun start() = onThread {
        startGl()
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        cameraTexture = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        for ((k, v) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, v)
        val c = AvmCamera.open()
        camera = c
        val w = c.width.takeIf { it > 0 } ?: STRIP_W
        val h = c.height.takeIf { it > 0 } ?: STRIP_H
        strip = w >= h * 3
        size = "${w}×$h #${c.id}"
        val st = SurfaceTexture(cameraTexture).apply { setDefaultBufferSize(w, h) }
        st.setOnFrameAvailableListener({
            signalled = true
            frame()
        }, handler)
        val s = Surface(st)
        texture = st
        surface = s
        c.start(s, st, CAMERA_FPS)
        // Some firmwares never say that a picture is there, so it is looked for as well.
        handler.postDelayed(::poll, 500)
    }

    private fun poll() {
        if (closed || signalled) return
        frame()
        handler.postDelayed(::poll, 1000L / CAMERA_FPS)
    }

    /** Sends the pictures to an encoder, or to none. */
    fun setEncoder(to: Surface?, width: Int, height: Int) = onThread {
        if (encoder != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, idle, idle, context)
            EGL14.eglDestroySurface(display, encoder)
            encoder = EGL14.EGL_NO_SURFACE
        }
        if (to != null) {
            encoder = EGL14.eglCreateWindowSurface(display, config, to, intArrayOf(EGL14.EGL_NONE), 0)
            check(encoder != EGL14.EGL_NO_SURFACE) { "no surface for the encoder" }
            encoderW = width
            encoderH = height
        }
    }

    private fun frame() {
        val st = texture ?: return
        if (closed) return
        try {
            st.updateTexImage()
        } catch (_: RuntimeException) {
            return
        }
        // The same picture as last time.
        if (st.timestamp == lastStamp) return
        lastStamp = st.timestamp
        frames++
        lastFrameUp = SystemClock.elapsedRealtime()
        st.getTransformMatrix(matrix)
        val now = SystemClock.elapsedRealtimeNanos()
        if (encoder != EGL14.EGL_NO_SURFACE && now - lastEncodedNs >= FRAME_NS) {
            lastEncodedNs = now
            EGL14.eglMakeCurrent(display, encoder, encoder, context)
            draw(encoderW, encoderH)
            // Video times are the uptime clock, which is what the route is tied to.
            EGLExt.eglPresentationTimeANDROID(display, encoder, now)
            EGL14.eglSwapBuffers(display, encoder)
            EGL14.eglMakeCurrent(display, idle, idle, context)
        }
        if (wantGrey && lastFrameUp - lastGreyMs >= GREY_EVERY_MS) {
            lastGreyMs = lastFrameUp
            val rgba = read(GREY_W, GREY_H)
            val grey = ByteArray(GREY_W * GREY_H)
            for (y in 0 until GREY_H) for (x in 0 until GREY_W) {
                // Read from the bottom up.
                val i = ((GREY_H - 1 - y) * GREY_W + x) * 4
                grey[y * GREY_W + x] =
                    (((rgba[i].toInt() and 0xFF) * 77 + (rgba[i + 1].toInt() and 0xFF) * 150 + (rgba[i + 2].toInt() and 0xFF) * 29) shr 8).toByte()
            }
            onGrey(grey)
        }
    }

    /** What the camera shows now, or null before the first picture. */
    fun picture(width: Int = 1280, height: Int = 960): Bitmap? = onThread {
        if (frames == 0L) return@onThread null
        val rgba = read(width, height)
        val flipped = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        rgba.rewind()
        flipped.copyPixelsFromBuffer(rgba)
        val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
        Bitmap.createBitmap(flipped, 0, 0, width, height, m, false).also { if (it !== flipped) flipped.recycle() }
    }

    private fun read(w: Int, h: Int): ByteBuffer {
        val b = buffers.getOrPut("$w×$h") {
            val fbo = IntArray(1)
            val tex = IntArray(1)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[0], 0)
            intArrayOf(fbo[0], tex[0])
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b[0])
        draw(w, h)
        val out = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, out)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return out
    }

    private fun draw(w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "camera"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "turn"), 1, false, matrix, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "strip"), if (strip) 1f else 0f)
        val at = GLES20.glGetAttribLocation(program, "at")
        GLES20.glEnableVertexAttribArray(at)
        CORNERS.position(0)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun startGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "no EGL" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        val recordable = 0x3142
        EGL14.eglChooseConfig(
            display,
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                recordable, 1, EGL14.EGL_NONE,
            ),
            0, configs, 0, 1, n, 0,
        )
        config = configs[0] ?: throw IllegalStateException("no EGL config")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "no GL" }
        program = GLES20.glCreateProgram()
        for ((type, source) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, source)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            GLES20.glAttachShader(program, s)
        }
        GLES20.glLinkProgram(program)
    }

    /** Gives the camera back. */
    fun close() {
        try {
            onThread {
                closed = true
                camera?.close()
                camera = null
                texture?.release()
                texture = null
                surface?.release()
                surface = null
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (encoder != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, encoder)
                    if (idle != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, idle)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                }
                EGL14.eglReleaseThread()
            }
        } catch (_: Exception) {
        }
        thread.quitSafely()
    }

    companion object {
        const val GREY_W = 160
        const val GREY_H = 120
        const val FPS = 15
        private const val CAMERA_FPS = 25
        private const val FRAME_NS = 1_000_000_000L / FPS - 8_000_000L
        private const val GREY_EVERY_MS = 190L
        private const val STRIP_W = 5120
        private const val STRIP_H = 960

        private val CORNERS = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)) }

        private const val VERTEX = "attribute vec2 at; varying vec2 uv; void main() { uv = at * 0.5 + 0.5; gl_Position = vec4(at, 0.0, 1.0); }"

        /** The strip holds, from the left: rear, left, right, front. */
        private const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 uv;
            uniform samplerExternalOES camera;
            uniform mat4 turn;
            uniform float strip;
            void main() {
                vec2 p = uv;
                if (strip > 0.5) {
                    float right = step(0.5, uv.x);
                    float above = step(0.5, uv.y);
                    float view = above > 0.5 ? (right > 0.5 ? 0.0 : 3.0) : 1.0 + right;
                    vec2 f = clamp(vec2(uv.x * 2.0 - right, uv.y * 2.0 - above), 0.002, 0.998);
                    p = vec2((view + f.x) / 4.0, f.y);
                }
                gl_FragColor = vec4(texture2D(camera, (turn * vec4(p, 0.0, 1.0)).xy).rgb, 1.0);
            }"""
    }
}
