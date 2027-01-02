// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import io.github.afropsycho.bydtriptracker.core.video.Lens
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shows a recording of the four cameras: all of them, or one by itself, and straightens what the fisheye
 * lenses bend. The video is drawn into [onInput]'s surface; that comes and goes with the view. Main thread only.
 */
@SuppressLint("ViewConstructor")
class LensView(context: Context, private val onInput: (Surface?) -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var painter: Painter? = null

    /** 0 all four, 1..4 front, rear, left, right. */
    var camera = 0
        set(v) {
            field = v
            painter?.look(v, flat)
        }

    /** Straight lines straight. Otherwise as the lens sees it, which shows more at the edges. */
    var flat = true
        set(v) {
            field = v
            painter?.look(camera, v)
        }

    init {
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) {
        val p = Painter(t, w, h) { from, input ->
            main.post { if (painter === from) onInput(input) else input.release() }
        }
        painter = p
        p.look(camera, flat)
    }

    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {
        painter?.resize(w, h)
    }

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        // The player lets go first, then the painter, which also releases the view's own texture.
        onInput(null)
        painter?.close()
        painter = null
        return false
    }

    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
}

private class Painter(private val target: SurfaceTexture, private var w: Int, private var h: Int, private val onInput: (Painter, Surface) -> Unit) {
    private val thread = HandlerThread("lens").apply { start() }
    private val handler = Handler(thread.looper)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var out: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val matrix = FloatArray(16)
    private var camera = 0
    private var flat = true
    private var any = false
    private var closed = false

    init {
        handler.post {
            try {
                start()
            } catch (_: RuntimeException) {
                // No picture then; the rest of the screen goes on.
                release()
            }
        }
    }

    fun look(camera: Int, flat: Boolean) = handler.post {
        this.camera = camera
        this.flat = flat
        draw()
    }

    fun resize(w: Int, h: Int) = handler.post {
        this.w = w
        this.h = h
        draw()
    }

    fun close() {
        handler.post {
            release()
            target.release()
        }
        thread.quitSafely()
    }

    private fun start() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "no EGL" }
        val configs = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(
            display,
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE,
            ),
            0, configs, 0, 1, IntArray(1), 0,
        )
        val config = configs[0] ?: throw IllegalStateException("no EGL config")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        out = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, out, out, context)) { "no GL" }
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
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0])
        for ((k, x) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, x)
        val st = SurfaceTexture(t[0])
        st.setOnFrameAvailableListener({
            if (!closed) {
                try {
                    st.updateTexImage()
                    st.getTransformMatrix(matrix)
                    any = true
                    draw()
                } catch (_: RuntimeException) {
                }
            }
        }, handler)
        texture = st
        val s = Surface(st)
        input = s
        onInput(this, s)
    }

    private fun draw() {
        if (closed || !any || program == 0) return
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        fun at(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glUniform1i(at("video"), 0)
        GLES20.glUniformMatrix4fv(at("turn"), 1, false, matrix, 0)
        GLES20.glUniform1f(at("one"), camera.toFloat())
        GLES20.glUniform1f(at("flat_"), if (flat) 1f else 0f)
        val wide = camera > 0
        GLES20.glUniform1f(at("span"), (if (wide) Lens.SPAN_ONE else Lens.SPAN_ALL).toFloat())
        GLES20.glUniform4f(at("lens"), Lens.F.toFloat(), Lens.K1.toFloat(), Lens.K2.toFloat(), Lens.SQUEEZE.toFloat())
        val a = GLES20.glGetAttribLocation(program, "at")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGL14.eglSwapBuffers(display, out)
    }

    private fun release() {
        if (closed) return
        closed = true
        input?.release()
        texture?.release()
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (out != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, out)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        }
        EGL14.eglReleaseThread()
    }

    private companion object {
        val CORNERS = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
                position(0)
            }

        const val VERTEX = "attribute vec2 at; varying vec2 uv; void main() { uv = at * 0.5 + 0.5; gl_Position = vec4(at, 0.0, 1.0); }"
        val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision highp float;\nuniform samplerExternalOES video;\n" + Lens.SHADER
    }
}
