// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.core.video.Clip
import java.io.File
import java.io.IOException

/**
 * Turns what comes out of the encoder into files: slices of a minute one after the other while
 * driving, and clips around events, which begin a little before the event thanks to the ring.
 */
class Footage(
    private val files: VideoFiles,
    private val boot: Int,
    private val slices: Boolean,
    private val encoder: () -> AvEncoder?,
    private val onClip: (Clip) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val ring = PacketRing(BEFORE_US + 1_000_000)
    private var slice: Mp4Writer? = null
    private var clip: Mp4Writer? = null
    private var clipReason = Clip.Reason.NONE
    private var clipUntilUs = 0L
    private var clipBytes = 0L
    private var closed = false

    /** A new file begins where a drive begins or ends, so that the two can be told apart. */
    @Volatile
    var driving = false
    private var sliceDriving = false
    private var count = 0

    val flagging: Boolean @Synchronized get() = clip != null

    @Synchronized
    fun add(p: Packet) {
        if (closed) return
        ring.add(p)
        val e = encoder() ?: return
        if (!e.ready) return
        try {
            if (slices) {
                val s = slice
                if (!p.sound && p.key && (s == null || s.firstUs >= 0 && (p.ptsUs - s.firstUs >= SLICE_US || sliceDriving != driving))) {
                    closeSlice()
                    slice = open(e)
                    sliceDriving = driving
                }
                slice?.write(p)
            }
            clip?.write(p)
            clipBytes += p.data.size
        } catch (x: Exception) {
            // Most likely the storage is full.
            onError("write: ${x.message}")
            drop()
        }
        if (clip != null && (p.ptsUs >= clipUntilUs || clipBytes >= LARGEST)) closeClip()
    }

    /** Something happens now. The clip goes on for as long as this is called again and again. */
    @Synchronized
    fun flag(reason: Clip.Reason) {
        if (closed) return
        val nowUs = SystemClock.elapsedRealtime() * 1000
        val c = clip
        if (c != null) {
            clipUntilUs = minOf(nowUs + AFTER_US, maxOf(clipUntilUs, c.firstUs + LONGEST_US))
            return
        }
        val e = encoder()?.takeIf { it.ready } ?: return
        try {
            val n = open(e)
            clip = n
            clipReason = reason
            clipUntilUs = nowUs + AFTER_US
            val earlier = ring.packets()
            earlier.forEach(n::write)
            clipBytes = earlier.sumOf { it.data.size.toLong() }
        } catch (x: Exception) {
            onError("write: ${x.message}")
            drop()
        }
    }

    private fun open(e: AvEncoder): Mp4Writer =
        Mp4Writer(File(files.root, "${SystemClock.elapsedRealtime()}_${count++}$PART"), e.videoFormat ?: throw IOException("no format"), e.soundFormat)

    private fun finish(w: Mp4Writer, kind: Clip.Kind, reason: Clip.Reason) {
        val first = w.firstUs
        val last = w.lastUs
        if (!w.close() || first < 0) {
            w.file.delete()
            return
        }
        val startUp = first / 1000
        val c = Clip(boot, startUp, last / 1000 + 1000 / Grabber.FPS, System.currentTimeMillis() - (SystemClock.elapsedRealtime() - startUp), kind, reason)
        if (w.file.renameTo(files.file(c))) onClip(c) else w.file.delete()
    }

    private fun closeSlice() {
        val s = slice ?: return
        slice = null
        finish(s, if (sliceDriving) Clip.Kind.DRIVE else Clip.Kind.STANDING, Clip.Reason.NONE)
    }

    private fun closeClip() {
        val c = clip ?: return
        clip = null
        finish(c, Clip.Kind.FLAGGED, clipReason)
    }

    /** Ends both files with what they have. */
    private fun drop() {
        closeSlice()
        closeClip()
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        drop()
        ring.clear()
    }

    companion object {
        const val PART = ".part"
        private const val SLICE_US = 60_000_000L
        private const val BEFORE_US = Clip.BEFORE_MS * 1000
        private const val AFTER_US = Clip.AFTER_MS * 1000

        /** Something that goes on for longer gets another clip. */
        private const val LONGEST_US = 300_000_000L

        /** The bot takes up to 40 MiB. */
        private const val LARGEST = 38_000_000L
    }
}
