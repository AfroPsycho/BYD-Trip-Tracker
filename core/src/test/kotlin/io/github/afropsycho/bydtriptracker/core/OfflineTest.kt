// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import io.github.afropsycho.bydtriptracker.core.nav.MapsLink
import io.github.afropsycho.bydtriptracker.core.offline.PackIndex
import io.github.afropsycho.bydtriptracker.core.offline.PmTiles
import io.github.afropsycho.bydtriptracker.core.offline.SearchText
import io.github.afropsycho.bydtriptracker.core.offline.Tiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

/** Every coordinate here is made up. */
class OfflineTest {
    // ---------- colours of the route ----------

    private fun drive(n: Int, speed: (Int) -> Double): Timeline {
        var d = 0.0
        return Timeline(
            listOf(
                List(n) { i ->
                    val v = speed(i)
                    if (i > 0) d += v / 3.6
                    Fix(tMs = i * 1000L, lat = 40.0 + d / 111_195.0, lon = 30.0, speedKmh = v, distM = d, altM = null, headingDeg = null, accuracyM = null)
                },
            ),
        )
    }

    private fun far(a: Int, b: Int): Int = listOf(16, 8, 0).maxOf { abs(((a shr it) and 255) - ((b shr it) and 255)) }

    @Test
    fun speedColoursRunIntoEachOther() {
        assertEquals(0x5BB8FF, SpeedColors.of(0.0))
        assertEquals(0xFF5A5F, SpeedColors.of(200.0))
        for (v in 0..180) assertTrue("jump at $v", far(SpeedColors.of(v.toDouble()), SpeedColors.of(v + 1.0)) <= 9)
    }

    @Test
    fun longTripsGetLongTransitionsAndZoomingInShortOnes() {
        // A long drive with one short slow spot in the middle.
        val t = drive(4000) { if (it in 2000..2010) 20.0 else 110.0 }
        val whole = RouteColors.pieces(t)
        assertTrue(whole.size in 300..1500)
        // Seen from afar the slow spot is softened...
        assertTrue(whole.minOf { it.speedKmh } > 60)
        // ...and close by it is there.
        val lat = t.lat[2005]
        val close = RouteColors.pieces(t, MapBox(lat - 0.002, 29.9, lat + 0.002, 30.1))
        assertTrue(close.minOf { it.speedKmh } < 40)
        assertTrue(close.all { p -> p.lat.all { abs(it - lat) < 0.01 } })
        // Neighbours never differ much, and there are no holes.
        for (i in 1 until whole.size) {
            assertTrue(far(SpeedColors.of(whole[i].speedKmh), SpeedColors.of(whole[i - 1].speedKmh)) < 60)
            assertEquals(whole[i - 1].lat.last(), whole[i].lat.first(), 1e-12)
        }
    }

    @Test
    fun nothingIsDrawnAcrossABreak() {
        val a = List(50) { Fix(tMs = it * 1000L, lat = 40.0 + it * 1e-4, lon = 30.0, speedKmh = 40.0, distM = it * 11.0, altM = null, headingDeg = null, accuracyM = null) }
        val b = List(50) { Fix(tMs = 900_000L + it * 1000L, lat = 41.0 + it * 1e-4, lon = 30.0, speedKmh = 40.0, distM = it * 11.0, altM = null, headingDeg = null, accuracyM = null) }
        val pieces = RouteColors.pieces(Timeline(listOf(a, b)))
        assertTrue(pieces.isNotEmpty())
        assertTrue(pieces.all { it.lat.max() - it.lat.min() < 0.1 })
        assertTrue(RouteColors.pieces(Timeline(emptyList())).isEmpty())
    }

    // ---------- map packs ----------

    private fun zip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private class Out {
        val o = ByteArrayOutputStream()
        fun v(x: Long): Out {
            var n = x
            while (n >= 128) {
                o.write((n and 127 or 128).toInt())
                n = n ushr 7
            }
            o.write(n.toInt())
            return this
        }
    }

    /** id, run, length, offset + 1 (0: right after the one before). */
    private fun directory(vararg e: LongArray): ByteArray {
        val w = Out().v(e.size.toLong())
        var last = 0L
        for (x in e) {
            w.v(x[0] - last)
            last = x[0]
        }
        for (k in 1..3) for (x in e) w.v(x[k])
        return zip(w.o.toByteArray())
    }

    @Test
    fun readsTilesThroughALeafDirectory() {
        val one = zip("world".toByteArray())
        val two = zip("deep".toByteArray())
        val deep = PmTiles.tileId(5, 18, 11)
        val leaf = directory(longArrayOf(deep, 3, two.size.toLong(), one.size + 1L))
        val root = directory(longArrayOf(0, 1, one.size.toLong(), 1), longArrayOf(deep, 0, leaf.size.toLong(), 1))
        val h = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        h.put("PMTiles".toByteArray()).put(3)
        h.putLong(127).putLong(root.size.toLong()).putLong(0).putLong(0)
        h.putLong(127L + root.size).putLong(leaf.size.toLong()).putLong(127L + root.size + leaf.size).putLong((one.size + two.size).toLong())
        h.put(97, 2).put(98, 2).put(100, 0).put(101, 14)
        val f = File.createTempFile("map", ".pmtiles")
        f.writeBytes(h.array() + root + leaf + one + two)
        PmTiles(f).use { p ->
            assertEquals("world", p.tile(0, 0, 0)?.let { String(it) })
            assertEquals("deep", p.tile(5, 18, 11)?.let { String(it) })
            assertNull(p.tile(1, 0, 0))
            assertNull(p.tile(15, 0, 0))
        }
        f.delete()
    }

    @Test
    fun tileNumbersFollowTheHilbertCurve() {
        assertEquals(0L, PmTiles.tileId(0, 0, 0))
        assertEquals(listOf(1L, 2L, 3L, 4L), listOf(PmTiles.tileId(1, 0, 0), PmTiles.tileId(1, 0, 1), PmTiles.tileId(1, 1, 1), PmTiles.tileId(1, 1, 0)))
        // From the examples of the specification.
        assertEquals(19078479L, PmTiles.tileId(12, 3423, 1763))
    }

    @Test
    fun packListIsRead() {
        val sha = "a".repeat(64)
        val i = PackIndex.parse(
            """{"files":{"map-06.pmtiles":{"bytes":123,"sha256":"$sha","date":"2027-01-01"},"../x":{"bytes":1,"sha256":"$sha"},"short":{"bytes":1,"sha256":"a"}},
            "provinces":[{"id":"06","name":"Ankara","bbox":[31,39,33,41]}]}""",
        )
        assertEquals(setOf("map-06.pmtiles"), i.files.keys)
        assertEquals(123L, i.files[i.provinces[0].file]?.bytes)
        assertEquals(true, i.provinces[0].box?.contains(40.0, 32.0))
    }

    @Test
    fun searchWordsLoseTheirDotsAndHooks() {
        assertEquals("sisli carsi igdir cinar", SearchText.plain("  Şişli ÇARŞI, Iğdır-Çınar "))
        assertEquals("sis* car*", SearchText.match("Şiş çar"))
        assertNull(SearchText.match(" -* "))
    }

    @Test
    fun areasStayWithinTheLimit() {
        val city = MapBox(40.9, 28.8, 41.1, 29.2)
        val depth = Tiles.depthFor(city, 3000)
        assertNotNull(depth)
        assertEquals(Tiles.count(city, depth!!), Tiles.cover(city, depth).size)
        assertTrue(Tiles.count(city, depth) <= 3000)
        assertNull(Tiles.depthFor(MapBox(36.0, 26.0, 42.0, 45.0), 3000))
        assertEquals(Triple(0, 0, 0), Tiles.cover(city, 3)[0])
    }

    // ---------- pasted links ----------

    private fun piece(lat: Double, lon: Double): String {
        val b = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0x15).putInt((lat * 1e6).toInt()).put(0x1d).putInt((lon * 1e6).toInt())
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b.array())
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    @Test
    fun sharedRouteKeepsItsStops() {
        val long = "https://maps.google.com/?geocode=" + enc(listOf(piece(40.1, 30.1), piece(40.2, 30.2), piece(40.3, -30.3)).joinToString(";")) +
            "&daddr=" + enc("İkinci Durak, Örnek to:40.3,-30.3") + "&saddr=Birinci&dirflg=d"
        val r = MapsLink.resolve("https://maps.app.goo.gl/abc?g_st=ic") { if ("goo.gl" in it) long else null }!!
        assertEquals(listOf(40.1, 40.2, 40.3), r.stops.map { it.lat })
        assertEquals("İkinci Durak, Örnek", r.stops[1].name)
        assertTrue(r.fromStart)
        assertNull(MapsLink.resolve("https://example.com/x") { "https://maps.google.com/?q=40.1,30.1" })
    }

    @Test
    fun linksOfAComputerAndSinglePlaces() {
        val r = MapsLink.parse("https://www.google.com/maps/dir/40.1,30.1/Yer+Bir/Yer+%C4%B0ki/@40,30,12z/data=!4m14!4m13!1m0!1m5!1m1!1s0x1:0x2!2m2!1d30.2!2d40.2!1m5!1m1!1s0x3:0x4!2m2!1d30.3!2d40.3!3e0")!!
        assertEquals(listOf(40.1, 40.2, 40.3), r.stops.map { it.lat })
        assertEquals("Yer İki", r.stops[2].name)
        fun one(u: String) = MapsLink.parse(u)!!.stops.single()
        assertEquals(40.11, one("https://www.google.com/maps/place/Bir+Yer/@40.0,30.0,17z/data=!3m1!4b1!4m6!3m5!1s0x1:0x2!8m2!3d40.11!4d30.22!16s").lat!!, 1e-9)
        assertEquals(40.5, one("https://www.google.com/maps/@40.5,30.5,15z").lat!!, 1e-9)
        assertEquals(40.5, one("https://www.google.com/maps/place/40%C2%B030'00.0%22N+30%C2%B030'00.0%22E/@1,1,17z").lat!!, 1e-6)
        assertNull(one("https://maps.google.com/?q=Bir+Yer,+Sokak&ftid=0x1:0x2").lat)
        assertEquals(2, MapsLink.parse("https://maps.google.com/?saddr=Konumum&daddr=40.1,30.1+to:40.2,30.2")!!.stops.size)
        assertNull(MapsLink.parse("https://www.google.com/maps"))
    }

    @Test
    fun findsLinksAndCoordinatesInPastedText() {
        assertEquals("https://maps.app.goo.gl/AbC", MapsLink.find("Bir Yer\nhttps://maps.app.goo.gl/AbC)."))
        assertEquals("https://maps.app.goo.gl/AbC", MapsLink.find("maps.app.goo.gl/AbC"))
        assertNull(MapsLink.find("Bir Yer"))
        assertEquals(40.5, MapsLink.coordinates("40.50, 30.25")!!.lat!!, 1e-9)
        assertEquals(30.25, MapsLink.coordinates("40,50 30,25")!!.lon!!, 1e-9)
        assertNull(MapsLink.coordinates("Sokak 12"))
    }
}
