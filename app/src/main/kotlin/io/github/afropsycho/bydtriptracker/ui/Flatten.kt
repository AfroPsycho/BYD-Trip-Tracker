// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.graphics.Bitmap
import io.github.afropsycho.bydtriptracker.core.video.Lens

/** Straightens single pictures of all four cameras. What LensView does for running video. Not on the main thread. */
internal object Flatten {
    private var w = 0
    private var h = 0
    private var map = IntArray(0)

    @Synchronized
    fun of(b: Bitmap): Bitmap {
        if (b.width != w || b.height != h) {
            w = b.width
            h = b.height
            map = Lens.map(w, h)
        }
        val from = IntArray(w * h)
        b.getPixels(from, 0, w, 0, 0, w, h)
        val to = IntArray(w * h) { i -> map[i].let { if (it < 0) BLACK else from[it] } }
        return Bitmap.createBitmap(to, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val BLACK = 0xFF000000.toInt()
}
