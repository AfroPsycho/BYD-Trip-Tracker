// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.offline

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * Reads single tiles out of a PMTiles archive (version 3): one file that holds a whole map, with a
 * directory of where each tile lies. Safe to use from several threads.
 */
class PmTiles(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    private val rootOffset: Long
    private val rootLength: Long
    private val leavesOffset: Long
    private val dataOffset: Long
    private val directoriesZipped: Boolean
    private val tilesZipped: Boolean
    val minZoom: Int
    val maxZoom: Int
    private val root: Directory
    private val leaves = object : LinkedHashMap<Long, Directory>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Directory>?): Boolean = size > 32
    }

    init {
        try {
            val h = read(0, HEADER)
            if (String(h, 0, 7, Charsets.US_ASCII) != "PMTiles" || h[7].toInt() != 3) throw IOException("not a PMTiles 3 file")
            rootOffset = long(h, 8)
            rootLength = long(h, 16)
            leavesOffset = long(h, 40)
            dataOffset = long(h, 56)
            directoriesZipped = compression(h[97])
            tilesZipped = compression(h[98])
            minZoom = h[100].toInt()
            maxZoom = h[101].toInt()
            root = Directory.parse(unzip(read(rootOffset, rootLength.toInt()), directoriesZipped))
        } catch (e: Exception) {
            raf.close()
            throw if (e is IOException) e else IOException("broken PMTiles file", e)
        }
    }

    private fun compression(b: Byte): Boolean = when (b.toInt()) {
        1 -> false
        2 -> true
        else -> throw IOException("unknown compression $b")
    }

    /** The tile, unpacked, or null when it is not in this archive. */
    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        if (z < minZoom || z > maxZoom) return null
        val id = tileId(z, x, y)
        var dir = root
        for (depth in 0..3) {
            val i = dir.find(id)
            if (i < 0) return null
            if (dir.run[i] > 0) {
                if (id >= dir.id[i] + dir.run[i]) return null
                return unzip(read(dataOffset + dir.offset[i], dir.length[i]), tilesZipped)
            }
            dir = leaf(dir.offset[i], dir.length[i])
        }
        return null
    }

    private fun leaf(offset: Long, length: Int): Directory {
        synchronized(leaves) { leaves[offset]?.let { return it } }
        val d = Directory.parse(unzip(read(leavesOffset + offset, length), directoriesZipped))
        synchronized(leaves) { leaves[offset] = d }
        return d
    }

    @Synchronized
    private fun read(at: Long, length: Int): ByteArray {
        val b = ByteArray(length)
        raf.seek(at)
        raf.readFully(b)
        return b
    }

    override fun close() = raf.close()

    private class Directory(val id: LongArray, val run: IntArray, val length: IntArray, val offset: LongArray) {
        /** The last entry that starts at or before [tile]. */
        fun find(tile: Long): Int {
            var lo = 0
            var hi = id.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (id[mid] <= tile) {
                    found = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return found
        }

        companion object {
            fun parse(b: ByteArray): Directory {
                var at = 0
                fun next(): Long {
                    var v = 0L
                    var shift = 0
                    while (true) {
                        val x = b[at++].toInt()
                        v = v or ((x and 0x7F).toLong() shl shift)
                        if (x and 0x80 == 0) return v
                        shift += 7
                    }
                }
                val n = next().toInt()
                var last = 0L
                val id = LongArray(n) { last += next(); last }
                val run = IntArray(n) { next().toInt() }
                val length = IntArray(n) { next().toInt() }
                val offset = LongArray(n)
                for (i in 0 until n) {
                    val v = next()
                    // Zero: right after the entry before it.
                    offset[i] = if (v == 0L && i > 0) offset[i - 1] + length[i - 1] else v - 1
                }
                return Directory(id, run, length, offset)
            }
        }
    }

    companion object {
        private const val HEADER = 127

        private fun long(b: ByteArray, at: Int): Long {
            var v = 0L
            for (i in 7 downTo 0) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
            return v
        }

        private fun unzip(b: ByteArray, zipped: Boolean): ByteArray =
            if (zipped) GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() } else b

        /** The number of a tile on the Hilbert curve, all lower zoom levels counted first. */
        fun tileId(z: Int, x: Int, y: Int): Long {
            var id = 0L
            for (t in 0 until z) id += 1L shl (2 * t)
            var a = x
            var b = y
            var s = (1 shl z) / 2
            while (s > 0) {
                val rx = if (a and s > 0) 1 else 0
                val ry = if (b and s > 0) 1 else 0
                id += s.toLong() * s * ((3 * rx) xor ry)
                if (ry == 0) {
                    if (rx == 1) {
                        a = s - 1 - (a and (s - 1))
                        b = s - 1 - (b and (s - 1))
                    }
                    val k = a
                    a = b
                    b = k
                }
                s /= 2
            }
            return id
        }
    }
}
