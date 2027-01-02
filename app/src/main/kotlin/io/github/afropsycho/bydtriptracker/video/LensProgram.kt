// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import io.github.afropsycho.bydtriptracker.core.video.Lens
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

private fun program(vertex: String, fragment: String): Int {
    val p = GLES20.glCreateProgram()
    for ((type, source) in listOf(GLES20.GL_VERTEX_SHADER to vertex, GLES20.GL_FRAGMENT_SHADER to fragment)) {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, source)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
        GLES20.glAttachShader(p, s)
    }
    GLES20.glLinkProgram(p)
    return p
}

private fun texture(target: Int): Int {
    val t = IntArray(1)
    GLES20.glGenTextures(1, t, 0)
    GLES20.glBindTexture(target, t[0])
    for ((k, x) in listOf(
        GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
        GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
    )) GLES20.glTexParameteri(target, k, x)
    return t[0]
}

private val CORNERS: FloatBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
    put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    position(0)
}

private fun square(program: Int) {
    val a = GLES20.glGetAttribLocation(program, "at")
    GLES20.glEnableVertexAttribArray(a)
    GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
}

/** Draws a recording of the four cameras: all of them or one, straightened or not. Belongs to the GL context it is made in. */
class LensProgram {
    private val program = program(VERTEX, "#extension GL_OES_EGL_image_external : require\nprecision highp float;\nuniform samplerExternalOES video;\n" + Lens.SHADER)

    /** What the video comes in by. */
    val texture = texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)

    /** [camera] 0 all four, 1..4 front, rear, left, right. */
    fun draw(w: Int, h: Int, matrix: FloatArray, camera: Int, flat: Boolean) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        fun at(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glUniform1i(at("video"), 0)
        GLES20.glUniformMatrix4fv(at("turn"), 1, false, matrix, 0)
        GLES20.glUniform1f(at("one"), camera.toFloat())
        GLES20.glUniform1f(at("flat_"), if (flat) 1f else 0f)
        GLES20.glUniform1f(at("span"), Lens.SPAN.toFloat())
        GLES20.glUniform4f(at("lens"), Lens.F.toFloat(), Lens.K1.toFloat(), Lens.K2.toFloat(), Lens.SQUEEZE.toFloat())
        square(program)
    }

    private companion object {
        const val VERTEX = "attribute vec2 at; varying vec2 uv; void main() { uv = at * 0.5 + 0.5; gl_Position = vec4(at, 0.0, 1.0); }"
    }
}

/** Puts a picture with see-through parts on top of what is there. */
class StickerProgram {
    private val program = program(VERTEX, FRAGMENT)
    private val texture = texture(GLES20.GL_TEXTURE_2D)
    private var made = false

    fun put(b: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        if (made) GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, b) else GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        made = true
    }

    /** In pixels from the lower left corner. */
    fun draw(x: Int, y: Int, w: Int, h: Int) {
        if (!made) return
        GLES20.glViewport(x, y, w, h)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "sticker"), 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        // Android keeps its pictures with the colours already multiplied.
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        square(program)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private companion object {
        // Pictures begin at the top, GL at the bottom.
        const val VERTEX = "attribute vec2 at; varying vec2 uv; void main() { uv = vec2(at.x * 0.5 + 0.5, 0.5 - at.y * 0.5); gl_Position = vec4(at, 0.0, 1.0); }"
        const val FRAGMENT = "precision mediump float; varying vec2 uv; uniform sampler2D sticker; void main() { gl_FragColor = texture2D(sticker, uv); }"
    }
}
