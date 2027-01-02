// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import io.github.afropsycho.bydtriptracker.core.video.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Small pictures for the list of recordings. Taken out of the videos once, one at a time, and kept in the cache. */
class Covers(context: Context, private val files: VideoFiles) {
    private val dir = File(context.cacheDir, "covers")

    suspend fun of(c: Clip): Bitmap? = withContext(Dispatchers.IO) {
        // A kept drive has another name but the same picture.
        val f = File(dir, "${c.boot}_${c.startUp}_${c.startMs}.jpg")
        BitmapFactory.decodeFile(f.path) ?: one.withLock { BitmapFactory.decodeFile(f.path) ?: take(c, f) }
    }

    private fun take(c: Clip, to: File): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(files.file(c).path)
            val b = r.getScaledFrameAtTime(c.coverMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, WIDTH, WIDTH * 3 / 4) ?: return null
            dir.mkdirs()
            try {
                to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            } catch (_: IOException) {
                to.delete()
            }
            return b
        } catch (_: RuntimeException) {
            // A broken file. It is listed without a picture.
            return null
        } finally {
            r.release()
        }
    }

    /** Lets go of the pictures whose videos are gone. */
    suspend fun tidy(clips: List<Clip>) = withContext(Dispatchers.IO) {
        val want = clips.mapTo(HashSet()) { "${it.boot}_${it.startUp}_${it.startMs}.jpg" }
        dir.listFiles()?.filter { it.name !in want }?.forEach { it.delete() }
    }

    private companion object {
        const val WIDTH = 480
        val one = Mutex()
    }
}
