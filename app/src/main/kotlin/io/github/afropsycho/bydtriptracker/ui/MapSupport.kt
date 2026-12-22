// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.view.MotionEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.Timeline
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** The standard OpenStreetMap tiles. The OSM tile policy needs a real User-Agent (set in App) and a visible credit. */
private val OSM_STANDARD = XYTileSource(
    "OpenStreetMap", 0, 19, 256, ".png",
    arrayOf("https://tile.openstreetmap.org/"),
    "© OpenStreetMap contributors",
)

/** A tile server given as a template such as https://host/{z}/{x}/{y}.png */
private class TemplateTileSource(
    name: String,
    private val template: String,
    attribution: String,
) : OnlineTileSourceBase(name, 0, 19, 256, "", arrayOf(template), attribution) {
    override fun getTileURLString(pMapTileIndex: Long): String = template
        .replace("{z}", MapTileIndex.getZoom(pMapTileIndex).toString())
        .replace("{x}", MapTileIndex.getX(pMapTileIndex).toString())
        .replace("{y}", MapTileIndex.getY(pMapTileIndex).toString())
}

fun createMapView(context: Context): MapView {
    val prefs = Prefs(context)
    val map = MapView(context)
    val template = prefs.tileUrl
    map.setTileSource(
        if (template.contains("{z}") && template.contains("{x}") && template.contains("{y}")) {
            TemplateTileSource("Custom", template, prefs.tileAttribution)
        } else {
            OSM_STANDARD
        },
    )
    map.setMultiTouchControls(true)
    map.isTilesScaledToDpi = true
    map.minZoomLevel = 3.0
    map.maxZoomLevel = 19.0
    map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
    map.controller.setZoom(5.0)
    map.controller.setCenter(GeoPoint(39.0, 35.0))
    return map
}

fun copyrightOverlay(context: Context): CopyrightOverlay = CopyrightOverlay(context).apply {
    setTextSize(12)
    setAlignBottom(true)
    setAlignRight(true)
}

/** Draws the car as an arrow that points in the direction of travel. */
class CarOverlay : Overlay() {
    var point: GeoPoint? = null
    var headingDeg: Float = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(61, 220, 151); style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val path = Path().apply {
        moveTo(0f, -26f)
        lineTo(18f, 20f)
        lineTo(0f, 10f)
        lineTo(-18f, 20f)
        close()
    }
    private val px = Point()

    override fun draw(c: Canvas, osmv: MapView, shadow: Boolean) {
        if (shadow) return
        val p = point ?: return
        osmv.projection.toPixels(p, px)
        c.save()
        c.translate(px.x.toFloat(), px.y.toFloat())
        c.rotate(headingDeg - osmv.mapOrientation)
        c.drawPath(path, fill)
        c.drawPath(path, edge)
        c.restore()
    }
}

class Pin(val point: GeoPoint, val label: String, val color: Int)

/** Round labelled pins: A and B for start and end, numbers for breaks. */
class PinOverlay : Overlay() {
    var pins: List<Pin> = emptyList()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 26f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }
    private val px = Point()

    override fun draw(c: Canvas, osmv: MapView, shadow: Boolean) {
        if (shadow) return
        for (pin in pins) {
            osmv.projection.toPixels(pin.point, px)
            fill.color = pin.color
            c.drawCircle(px.x.toFloat(), px.y.toFloat(), 20f, fill)
            c.drawCircle(px.x.toFloat(), px.y.toFloat(), 20f, edge)
            c.drawText(pin.label, px.x.toFloat(), px.y + 9f, text)
        }
    }
}

/** Passes a tap on empty map to [onTap]. Keep it as the last overlay so it sees taps first. */
fun tapOverlay(onTap: (GeoPoint) -> Unit): MapEventsOverlay =
    MapEventsOverlay(object : MapEventsReceiver {
        override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
            onTap(p)
            return true
        }

        override fun longPressHelper(p: GeoPoint): Boolean = false
    })

fun speedColor(kmh: Double): Int = when {
    kmh < 30 -> Color.rgb(91, 184, 255)
    kmh < 60 -> Color.rgb(61, 220, 151)
    kmh < 90 -> Color.rgb(255, 214, 10)
    kmh < 120 -> Color.rgb(255, 150, 50)
    else -> Color.rgb(255, 90, 95)
}

fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dl = Math.toRadians(lon2 - lon1)
    val y = sin(dl) * cos(p2)
    val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

/** Heading to draw the car with: the GPS bearing when there is one, otherwise from neighbouring points. */
fun headingAt(t: Timeline, i: Int): Float {
    val h = t.headingDeg[i]
    if (!h.isNaN()) return h.toFloat()
    val a = (i - 3).coerceAtLeast(0)
    val b = (i + 3).coerceAtMost(t.size - 1)
    if (a == b) return 0f
    return bearing(t.lat[a], t.lon[a], t.lat[b], t.lon[b]).toFloat()
}

private fun routePolylines(t: Timeline): List<Polyline> {
    val out = ArrayList<Polyline>()
    if (t.size == 0) return out
    val cutAfter = HashSet<Int>()
    for (b in t.breaks) cutAfter.add(b.afterIndex)
    val stride = max(1, t.size / 4000)

    var cur = ArrayList<GeoPoint>()
    var runColor = speedColor(t.speedKmh[0])

    fun flush() {
        if (cur.size >= 2) {
            out.add(
                Polyline().apply {
                    outlinePaint.color = runColor
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    setPoints(cur)
                },
            )
        }
    }

    for (i in 0 until t.size) {
        val last = i == t.size - 1
        val cut = i in cutAfter
        if (i % stride != 0 && !last && !cut) continue
        val color = speedColor(t.speedKmh[i])
        val pt = GeoPoint(t.lat[i], t.lon[i])
        if (color != runColor && cur.isNotEmpty()) {
            // Start the next colour at the previous point so the line has no gap.
            val prev = cur.last()
            flush()
            cur = arrayListOf(prev)
            runColor = color
        }
        cur.add(pt)
        if (cut) {
            flush()
            cur = ArrayList()
            runColor = color
        }
    }
    flush()
    return out
}

private fun breakLines(t: Timeline): List<Polyline> = t.breaks.map { b ->
    Polyline().apply {
        outlinePaint.color = Color.rgb(143, 161, 174)
        outlinePaint.strokeWidth = 5f
        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
        setPoints(listOf(GeoPoint(b.fromLat, b.fromLon), GeoPoint(b.toLat, b.toLon)))
    }
}

private fun zoomTo(map: MapView, t: Timeline) {
    if (t.size == 0) return
    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minLon = Double.MAX_VALUE
    var maxLon = -Double.MAX_VALUE
    for (i in 0 until t.size) {
        minLat = minOf(minLat, t.lat[i]); maxLat = maxOf(maxLat, t.lat[i])
        minLon = minOf(minLon, t.lon[i]); maxLon = maxOf(maxLon, t.lon[i])
    }
    map.post {
        if (maxLat - minLat < 1e-4 && maxLon - minLon < 1e-4) {
            map.controller.setZoom(17.0)
            map.controller.setCenter(GeoPoint((minLat + maxLat) / 2, (minLon + maxLon) / 2))
        } else {
            map.zoomToBoundingBox(BoundingBox(maxLat, maxLon, minLat, minLon), false, 90)
        }
    }
}

/** Lifecycle wiring every MapView needs. */
@Composable
fun MapLifecycle(map: MapView) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, map) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        map.onResume()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            map.onPause()
            map.onDetach()
        }
    }
}

/**
 * The route of a journey on the map: coloured by speed, dashed lines across breaks, A and B pins,
 * numbered break pins, the car at [cursor] and an optional highlighted range.
 */
@Composable
fun RouteMap(
    timeline: Timeline,
    cursor: Int,
    range: IntRange?,
    showBreaks: Boolean,
    modifier: Modifier = Modifier,
    onTapIndex: (Int) -> Unit,
) {
    val context = LocalContext.current
    val map = remember { createMapView(context) }
    val car = remember { CarOverlay() }
    val pins = remember { PinOverlay() }
    val highlight = remember {
        Polyline().apply {
            outlinePaint.color = Color.argb(150, 255, 255, 255)
            outlinePaint.strokeWidth = 20f
            outlinePaint.strokeCap = Paint.Cap.ROUND
        }
    }
    MapLifecycle(map)

    LaunchedEffect(timeline, showBreaks) {
        map.overlays.clear()
        map.overlays.add(copyrightOverlay(context))
        map.overlays.add(highlight)
        map.overlays.addAll(routePolylines(timeline))
        if (showBreaks) map.overlays.addAll(breakLines(timeline))

        val list = ArrayList<Pin>()
        if (timeline.size > 0) {
            list.add(Pin(GeoPoint(timeline.lat[0], timeline.lon[0]), "A", Color.rgb(40, 160, 100)))
            val e = timeline.size - 1
            list.add(Pin(GeoPoint(timeline.lat[e], timeline.lon[e]), "B", Color.rgb(220, 70, 75)))
            if (showBreaks) {
                for ((n, b) in timeline.breaks.withIndex()) {
                    list.add(Pin(GeoPoint(b.fromLat, b.fromLon), (n + 1).toString(), Color.rgb(120, 130, 140)))
                }
            }
        }
        pins.pins = list
        map.overlays.add(pins)
        map.overlays.add(car)
        map.overlays.add(tapOverlay { p -> onTapIndex(timeline.nearestIndex(p.latitude, p.longitude)) })
        zoomTo(map, timeline)
        map.invalidate()
    }

    LaunchedEffect(timeline, cursor) {
        if (timeline.size == 0) return@LaunchedEffect
        val i = cursor.coerceIn(0, timeline.size - 1)
        val p = GeoPoint(timeline.lat[i], timeline.lon[i])
        car.point = p
        car.headingDeg = headingAt(timeline, i)
        val box = map.boundingBox
        if (map.height > 0 && !box.contains(p)) map.controller.setCenter(p)
        map.invalidate()
    }

    LaunchedEffect(timeline, range) {
        if (range == null || timeline.size == 0) {
            highlight.setPoints(emptyList())
        } else {
            val a = range.first.coerceIn(0, timeline.size - 1)
            val b = range.last.coerceIn(a, timeline.size - 1)
            val stride = max(1, (b - a) / 1500)
            val pts = ArrayList<GeoPoint>()
            var i = a
            while (i <= b) {
                pts.add(GeoPoint(timeline.lat[i], timeline.lon[i]))
                i += stride
            }
            if (b % stride != a % stride || pts.size < 2) pts.add(GeoPoint(timeline.lat[b], timeline.lon[b]))
            highlight.setPoints(pts)
        }
        map.invalidate()
    }

    AndroidView(factory = { map }, modifier = modifier.fillMaxSize())
}

/** A small map that follows the car and draws the trip so far. */
@Composable
fun LiveMap(
    lat: Double?,
    lon: Double?,
    headingDeg: Double?,
    trailLat: DoubleArray,
    trailLon: DoubleArray,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val map = remember { createMapView(context) }
    val car = remember { CarOverlay() }
    val trail = remember {
        Polyline().apply {
            outlinePaint.color = Color.rgb(61, 220, 151)
            outlinePaint.strokeWidth = 9f
            outlinePaint.strokeCap = Paint.Cap.ROUND
        }
    }
    val centred = remember { booleanArrayOf(false) }
    MapLifecycle(map)

    LaunchedEffect(Unit) {
        map.overlays.add(copyrightOverlay(context))
        map.overlays.add(trail)
        map.overlays.add(car)
    }

    LaunchedEffect(trailLat, trailLon) {
        val n = trailLat.size
        val stride = max(1, n / 2000)
        val pts = ArrayList<GeoPoint>()
        var i = 0
        while (i < n) {
            pts.add(GeoPoint(trailLat[i], trailLon[i]))
            i += stride
        }
        if (n > 0 && (n - 1) % stride != 0) pts.add(GeoPoint(trailLat[n - 1], trailLon[n - 1]))
        trail.setPoints(pts)
        map.invalidate()
    }

    LaunchedEffect(lat, lon, headingDeg) {
        if (lat == null || lon == null) return@LaunchedEffect
        val p = GeoPoint(lat, lon)
        car.point = p
        car.headingDeg = (headingDeg ?: 0.0).toFloat()
        if (!centred[0]) {
            map.controller.setZoom(16.0)
            centred[0] = true
        }
        map.controller.setCenter(p)
        map.invalidate()
    }

    AndroidView(
        factory = { map },
        modifier = modifier.fillMaxSize(),
        update = {
            // A touch on the map is fine; it just keeps following the car on the next fix.
            it.setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) v.performClick()
                false
            }
        },
    )
}
