// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import io.github.afropsycho.bydtriptracker.core.maps.Corridor
import io.github.afropsycho.bydtriptracker.core.maps.KeepRule
import io.github.afropsycho.bydtriptracker.core.maps.RoadNames
import io.github.afropsycho.bydtriptracker.core.maps.RoadTile
import io.github.afropsycho.bydtriptracker.core.nav.FloatBox
import io.github.afropsycho.bydtriptracker.core.nav.Maneuver
import io.github.afropsycho.bydtriptracker.core.nav.MapsLink
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.RouteStep
import io.github.afropsycho.bydtriptracker.core.nav.RouteStop
import io.github.afropsycho.bydtriptracker.core.nav.RouteText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sinh

/** Every coordinate here is made up. */
class MapsTest {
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

    // ---------- road names ----------

    private class Out {
        val o = ByteArrayOutputStream()
        fun v(x: Int): Out {
            var n = x
            while (n >= 128) {
                o.write(n and 127 or 128)
                n = n ushr 7
            }
            o.write(n)
            return this
        }

        fun part(field: Int, b: ByteArray): Out {
            v(field shl 3 or 2).v(b.size)
            o.write(b)
            return this
        }

        fun text(field: Int, s: String) = part(field, s.toByteArray())
        fun bytes(): ByteArray = o.toByteArray()
    }

    private fun zz(n: Int) = (n shl 1) xor (n shr 31)

    /** A layer with straight roads: name, class, and from where to where in a tile of 4096. */
    private fun layer(name: String, vararg roads: Pair<List<String>, List<Int>>): ByteArray {
        val l = Out().text(1, name)
        val values = ArrayList<String>()
        for ((words, p) in roads) {
            val tags = Out()
            for ((k, w) in words.withIndex()) {
                tags.v(k).v(values.size)
                values.add(w)
            }
            val shape = Out().v(1 shl 3 or 1).v(zz(p[0])).v(zz(p[1])).v(1 shl 3 or 2).v(zz(p[2] - p[0])).v(zz(p[3] - p[1]))
            l.part(2, Out().part(2, tags.bytes()).part(4, shape.bytes()).bytes())
        }
        l.text(3, "name").text(3, "class")
        for (v in values) l.part(4, Out().text(1, v).bytes())
        return l.bytes()
    }

    private fun zip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    @Test
    fun theRoadUnderTheCarIsNamed() {
        val names = layer(
            "transportation_name",
            listOf("Örnek Caddesi", "primary") to listOf(0, 2048, 4096, 2048),
            listOf("Deneme Sokak", "minor") to listOf(2048, 0, 2048, 4096),
            listOf("Patika", "path") to listOf(0, 1000, 4096, 1000),
        )
        val tile = zip(Out().part(3, layer("water", listOf("Göl", "lake") to listOf(0, 0, 9, 9))).part(3, names).bytes())
        val cut = RoadTile.cut(tile)!!
        assertTrue(cut.size in names.size..names.size + 4)
        assertEquals(listOf("Örnek Caddesi", "Deneme Sokak"), RoadTile.parse(cut).roads.map { it.name })
        assertNull(RoadTile.cut(Out().part(3, layer("water")).bytes()))
        assertNull(RoadTile.cut(byteArrayOf(26, 127, 1)))
        assertTrue(RoadTile.parse(byteArrayOf(1, 2, 3)).roads.isEmpty())

        val id = Corridor.at(14, 40.0, 30.0)
        fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * (id.y + y) / 16384))))
        fun lon(x: Double) = (id.x + x) / 16384 * 360 - 180
        val r = RoadNames { x, y -> if (x == id.x && y == id.y) RoadTile.parse(cut) else null }
        // Close to the crossing the direction decides.
        assertEquals("Örnek Caddesi", r.at(lat(0.501), lon(0.502), 90.0))
        assertEquals("Deneme Sokak", r.at(lat(0.501), lon(0.502), 0.0))
        assertEquals("Deneme Sokak", r.at(lat(0.9), lon(0.5)))
        assertNull(r.at(lat(0.25), lon(0.2)))
        assertNull(r.at(41.0, 31.0))
    }

    // ---------- what is kept for a route ----------

    @Test
    fun theStripAlongARouteIsNarrowAndWithoutHoles() {
        val lat = DoubleArray(11) { 40.0 + it * 0.05 }
        val lon = DoubleArray(11) { 30.0 + it * 0.05 }
        val all = Corridor.tiles(lat, lon, 5_000)
        for (i in 0..1000) assertTrue(Corridor.at(14, 40.0 + i * 0.0005, 30.0 + i * 0.0005) in all)
        // About 70 km, a good 2 km a tile: a whole square would be a thousand and more.
        assertTrue("${all.size}", all.size in 80..400)
        assertEquals(50, Corridor.tiles(lat, lon, 50).size)
        assertTrue(Corridor.at(14, 40.0, 30.0) in Corridor.tiles(lat, lon, 50))
    }

    @Test
    fun whatIsKeptGoesAfterADay() {
        assertFalse(KeepRule.over(1_000, 1_000 + KeepRule.DAY_MS - 1, false))
        assertTrue(KeepRule.over(1_000, 1_000 + KeepRule.DAY_MS, false))
        assertFalse(KeepRule.over(1_000, 1_000 + 2 * KeepRule.DAY_MS, true))
        // A clock a little behind, as after a start without internet, but not one that is far off.
        assertFalse(KeepRule.over(5_000, 1_000, false))
        assertTrue(KeepRule.over(1_000 + KeepRule.DAY_MS, 1_000, false))
    }

    @Test
    fun aKeptRouteComesBackTheSame() {
        val stop = Place("Ara \"durak\"", "", 40.1, 30.0)
        val end = Place("Hedef", "Örnek Mah.", 40.2, 30.0)
        val r = NavRoute(
            doubleArrayOf(40.0, 40.1, 40.2), doubleArrayOf(30.0, 30.0, 30.0),
            listOf(RouteStep(0.0, 0.0, Maneuver.DEPART), RouteStep(15_000.0, 700.0, Maneuver.ROUNDABOUT, "D-100", 2), RouteStep(22_000.0, 1_000.0, Maneuver.ARRIVE)),
            1_000.0, end, listOf(RouteStop(stop, 11_119.5)),
        )
        val k = RouteText.read(RouteText.write(RouteText.Kept(r, listOf(stop, end), 77)))!!
        assertEquals(77L, k.savedMs)
        assertEquals(listOf(stop, end), k.stops)
        assertEquals(r.steps, k.route.steps)
        assertEquals(r.via, k.route.via)
        assertEquals(r.lengthM, k.route.lengthM, 1e-6)
        assertNull(RouteText.read("{\"at\":1"))
        assertNull(RouteText.read("{}"))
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

    @Test
    fun floatingMapStaysOnTheScreen() {
        val b = FloatBox(0.5, 0.1, 0.3, 0.4)
        assertEquals(listOf(960, 99, 576, 396), b.on(1920, 990).toList())
        assertEquals(0.7, b.moved(5.0, 0.0).x, 1e-9)
        assertEquals(0.6, b.moved(0.0, 5.0).y, 1e-9)
        assertEquals(0.0, b.moved(-5.0, -5.0).x, 1e-9)
        // Pulled at the corner: the other corner stays where it is.
        val big = b.resized(5.0, 5.0)
        assertArrayEquals(doubleArrayOf(0.5, 0.1, 0.5, 0.9), doubleArrayOf(big.x, big.y, big.w, big.h), 1e-9)
        val small = b.resized(-5.0, -5.0)
        assertArrayEquals(doubleArrayOf(0.5, 0.1, FloatBox.MIN_W, FloatBox.MIN_H), doubleArrayOf(small.x, small.y, small.w, small.h), 1e-9)
        assertEquals(b, FloatBox.parse(b.toString()))
        assertEquals(FloatBox(), FloatBox.parse(null))
        assertEquals(FloatBox(), FloatBox.parse("1;2"))
        assertEquals(FloatBox(0.0, 0.0, 1.0, 1.0), FloatBox.parse("NaN;-3;9;9"))
    }
}
