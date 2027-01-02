// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core.maps

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/** The named roads of one vector tile, in parts of the tile: 0..1 from west to east and from north to south. */
class RoadTile(val roads: List<Road>) {
    class Road(val name: String, val x: FloatArray, val y: FloatArray)

    companion object {
        private const val LAYER = "transportation_name"
        private val NOT_FOR_CARS = setOf("path", "rail", "transit", "ferry", "aerialway")

        /** Only the layer with the road names, which is a small tile of its own. Null when the tile has none or is damaged. */
        fun cut(tile: ByteArray): ByteArray? = guarded {
            val b = unzip(tile)
            val p = Pbf(b, 0, b.size)
            var out: ByteArray? = null
            while (p.more()) {
                val from = p.at
                val isLayer = p.field() == 3
                if (isLayer && nameOf(p.sub()) == LAYER) out = b.copyOfRange(from, p.at) else if (!isLayer) p.skip()
            }
            out
        }

        fun parse(tile: ByteArray): RoadTile = guarded {
            val b = unzip(tile)
            val p = Pbf(b, 0, b.size)
            val out = ArrayList<Road>()
            while (p.more()) {
                if (p.field() != 3) {
                    p.skip()
                    continue
                }
                val l = p.sub()
                if (nameOf(l.copy()) == LAYER) layer(l, out)
            }
            RoadTile(out)
        } ?: RoadTile(emptyList())

        private fun <T> guarded(work: () -> T): T? = try {
            work()
        } catch (_: Exception) {
            null
        }

        private fun unzip(b: ByteArray): ByteArray =
            if (b.size > 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte()) GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() } else b

        private fun nameOf(p: Pbf): String {
            while (p.more()) if (p.field() == 1) return p.text() else p.skip()
            return ""
        }

        private fun layer(p: Pbf, out: MutableList<Road>) {
            val keys = ArrayList<String>()
            val values = ArrayList<String?>()
            val features = ArrayList<Pbf>()
            var extent = 4096
            while (p.more()) when (p.field()) {
                2 -> features.add(p.sub())
                3 -> keys.add(p.text())
                4 -> {
                    val v = p.sub()
                    var s: String? = null
                    while (v.more()) if (v.field() == 1) s = v.text() else v.skip()
                    values.add(s)
                }
                5 -> extent = p.number().toInt().coerceAtLeast(1)
                else -> p.skip()
            }
            for (f in features) {
                val tags = HashMap<String, String>()
                var shape: Pbf? = null
                while (f.more()) when (f.field()) {
                    2 -> {
                        val t = f.sub()
                        while (t.more()) {
                            val k = keys[t.number().toInt()]
                            values[t.number().toInt()]?.let { tags[k] = it }
                        }
                    }
                    4 -> shape = f.sub()
                    else -> f.skip()
                }
                if (tags["class"] in NOT_FOR_CARS) continue
                val name = (tags["name"] ?: tags["ref"])?.trim().orEmpty()
                if (name.isNotEmpty() && shape != null) lines(shape, extent.toFloat(), name, out)
            }
        }

        private fun lines(g: Pbf, extent: Float, name: String, out: MutableList<Road>) {
            var x = 0
            var y = 0
            var xs = ArrayList<Float>()
            var ys = ArrayList<Float>()
            fun done() {
                if (xs.size > 1) out.add(Road(name, xs.toFloatArray(), ys.toFloatArray()))
                xs = ArrayList()
                ys = ArrayList()
            }
            while (g.more()) {
                val c = g.number().toInt()
                val kind = c and 7
                if (kind != 1 && kind != 2) continue
                for (i in 0 until (c ushr 3)) {
                    if (kind == 1) done()
                    x += zigzag(g.number().toInt())
                    y += zigzag(g.number().toInt())
                    xs.add(x / extent)
                    ys.add(y / extent)
                }
            }
            done()
        }

        private fun zigzag(n: Int) = (n ushr 1) xor -(n and 1)
    }

    /** As much of the protobuf format as tiles need. Runs off the end of damaged ones with an exception. */
    private class Pbf(private val b: ByteArray, var at: Int, private val end: Int) {
        private var wire = 0

        fun more() = at < end

        fun copy() = Pbf(b, at, end)

        fun number(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                if (at >= end || shift > 63) throw IllegalStateException("broken tile")
                val x = b[at++].toInt()
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return v
                shift += 7
            }
        }

        fun field(): Int {
            val n = number().toInt()
            wire = n and 7
            return n ushr 3
        }

        fun sub(): Pbf {
            val n = number()
            if (wire != 2 || n < 0 || n > end - at) throw IllegalStateException("broken tile")
            return Pbf(b, at, at + n.toInt()).also { at += n.toInt() }
        }

        fun text(): String = sub().let { String(b, it.at, it.end - it.at, Charsets.UTF_8) }

        fun skip() {
            when (wire) {
                0 -> number()
                1 -> at += 8
                2 -> sub()
                5 -> at += 4
                else -> throw IllegalStateException("broken tile")
            }
        }
    }
}

/** Tells which road a place lies on, out of map tiles that are already on the device. Never asks the internet. */
class RoadNames(private val tile: (x: Int, y: Int) -> RoadTile?) {
    /**
     * The road at the place, or null when there is none within [withinM]. With a [headingDeg], crossing roads
     * have to be closer than the one the car follows, and [before], the last answer, wins when it is about as close.
     */
    fun at(lat: Double, lon: Double, headingDeg: Double? = null, before: String? = null, withinM: Double = 30.0): String? {
        if (lat.isNaN() || lon.isNaN() || abs(lat) > 85) return null
        val n = (1 shl ZOOM).toDouble()
        val gx = (lon + 180) / 360 * n
        val gy = (1 - asinh(tan(lat * PI / 180)) / PI) / 2 * n
        val tx = floor(gx).toInt()
        val ty = floor(gy).toInt()
        val t = tile(tx, ty) ?: return null
        val px = gx - tx
        val py = gy - ty
        val side = 40_075_016.686 * cos(lat * PI / 180) / n
        var best: String? = null
        var least = Double.MAX_VALUE
        for (r in t.roads) for (i in 1 until r.x.size) {
            val ax = (r.x[i - 1] - px) * side
            val ay = (r.y[i - 1] - py) * side
            val dx = (r.x[i] - r.x[i - 1]) * side
            val dy = (r.y[i] - r.y[i - 1]) * side
            val long2 = dx * dx + dy * dy
            val u = if (long2 <= 0) 0.0 else (-(ax * dx + ay * dy) / long2).coerceIn(0.0, 1.0)
            val d = hypot(ax + dx * u, ay + dy * u)
            if (d > withinM) continue
            var cost = d
            // North is up, and y grows downwards.
            if (headingDeg != null && !headingDeg.isNaN()) cost += ACROSS_M * abs(sin(headingDeg * PI / 180 - atan2(dx, -dy)))
            if (r.name == before) cost -= STAY_M
            if (cost < least) {
                least = cost
                best = r.name
            }
        }
        return best
    }

    companion object {
        /** The deepest zoom of the tiles. It has all roads. */
        const val ZOOM = 14
        private const val ACROSS_M = 25.0
        private const val STAY_M = 8.0
    }
}
