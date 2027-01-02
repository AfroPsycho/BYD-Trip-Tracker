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
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import io.github.afropsycho.bydtriptracker.video.LensProgram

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
    private var program: LensProgram? = null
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
        val p = LensProgram()
        program = p
        val st = SurfaceTexture(p.texture)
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
        if (closed || !any) return
        program?.draw(w, h, matrix, camera, flat)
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
}
