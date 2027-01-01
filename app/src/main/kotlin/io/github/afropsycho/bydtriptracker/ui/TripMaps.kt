// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.graphics.PointF
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.ColoredPiece
import io.github.afropsycho.bydtriptracker.core.MapBox
import io.github.afropsycho.bydtriptracker.core.RouteColors
import io.github.afropsycho.bydtriptracker.core.SpeedColors
import io.github.afropsycho.bydtriptracker.core.Timeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.hypot
import kotlin.math.max

private const val VIDEO = "trip-video"
private const val RANGE = "trip-range"
private const val WHOLE = "trip-whole"
private const val CLOSE = "trip-close"
private const val BREAKS = "trip-breaks"
private const val PINS = "trip-pins"
private const val MARKS = "trip-marks"
private const val CAR = "trip-car"

/** A recorded trip on a map: the same lines and colours on every screen that shows one. */
internal class TripLayers(private val style: Style) {
    private val video = source(VIDEO)
    private val range = source(RANGE)
    private val whole = source(WHOLE)
    private val close = source(CLOSE)
    private val breaks = source(BREAKS)
    private val pins = source(PINS)
    private val marks = source(MARKS)
    private val car = source(CAR)
    private val images = HashSet<String>()

    init {
        style.addImage(CAR, arrowBitmap(66))
        // The parts with video have a violet edge on both sides of the coloured line.
        style.addLayer(line(VIDEO, VIDEO, 15f).withProperties(PropertyFactory.lineColor("#B58CFF")))
        style.addLayer(line(RANGE, RANGE, 15f).withProperties(PropertyFactory.lineColor("#FFFFFF"), PropertyFactory.lineOpacity(0.7f)))
        for (id in listOf(WHOLE, CLOSE)) {
            style.addLayer(line(id, id, 6.5f).withProperties(PropertyFactory.lineColor(Expression.toColor(Expression.get("color")))))
        }
        style.addLayer(
            line(BREAKS, BREAKS, 3.5f).withProperties(
                PropertyFactory.lineColor("#8FA1AE"),
                PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                PropertyFactory.lineDasharray(arrayOf(3f, 2f)),
            ),
        )
        style.addLayer(
            SymbolLayer(MARKS, MARKS).withProperties(
                PropertyFactory.iconImage(Expression.get("image")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        style.addLayer(
            CircleLayer("$PINS-ring", PINS).withProperties(
                PropertyFactory.circleRadius(15f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            ),
        )
        style.addLayer(
            SymbolLayer(PINS, PINS).withProperties(
                PropertyFactory.iconImage(Expression.get("image")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        style.addLayer(
            CircleLayer("$CAR-ring", CAR).withProperties(
                PropertyFactory.circleRadius(20f),
                PropertyFactory.circleColor("#12A06A"),
                PropertyFactory.circleOpacity(0.35f),
            ),
        )
        style.addLayer(
            SymbolLayer(CAR, CAR).withProperties(
                PropertyFactory.iconImage(CAR),
                PropertyFactory.iconRotate(Expression.get("bearing")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }

    private fun source(id: String) = GeoJsonSource(id).also { style.addSource(it) }

    private fun line(id: String, source: String, width: Float) = LineLayer(id, source).withProperties(
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )

    fun showWhole(pieces: List<ColoredPiece>) = whole.setGeoJson(collection(pieces))

    /** The part on screen in finer steps, drawn over the whole. */
    fun showClose(pieces: List<ColoredPiece>) = close.setGeoJson(collection(pieces))

    private fun collection(pieces: List<ColoredPiece>) = FeatureCollection.fromFeatures(
        pieces.map { p ->
            Feature.fromGeometry(lineOf(p.lat, p.lon)).also { it.addStringProperty("color", SpeedColors.hex(p.speedKmh)) }
        },
    )

    /** One colour for the whole line: the trip being driven. */
    fun showTrail(lat: DoubleArray, lon: DoubleArray) {
        if (lat.size < 2) {
            whole.setGeoJson(NOTHING)
            return
        }
        val stride = max(1, lat.size / 2000)
        val points = ArrayList<Point>()
        for (i in lat.indices step stride) points.add(Point.fromLngLat(lon[i], lat[i]))
        points.add(Point.fromLngLat(lon.last(), lat.last()))
        whole.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(points)).also { it.addStringProperty("color", "#3DDC97") })
    }

    fun showStops(t: Timeline, showBreaks: Boolean) {
        breaks.setGeoJson(
            FeatureCollection.fromFeatures(
                if (!showBreaks) emptyList()
                else t.breaks.map { Feature.fromGeometry(lineOf(doubleArrayOf(it.fromLat, it.toLat), doubleArrayOf(it.fromLon, it.toLon))) },
            ),
        )
        val list = ArrayList<Feature>()
        if (t.size > 0) {
            if (showBreaks) for ((n, b) in t.breaks.withIndex()) list.add(pin(b.fromLat, b.fromLon, (n + 1).toString(), PIN_BREAK))
            list.add(pin(t.lat[0], t.lon[0], "A", PIN_START))
            list.add(pin(t.lat[t.size - 1], t.lon[t.size - 1], "B", PIN_END))
        }
        pins.setGeoJson(FeatureCollection.fromFeatures(list))
    }

    private fun pin(lat: Double, lon: Double, label: String, color: Int): Feature {
        val name = "pin-$label"
        if (images.add(name)) style.addImage(name, pinBitmap(label, color))
        return Feature.fromGeometry(Point.fromLngLat(lon, lat)).also {
            it.addStringProperty("image", name)
            it.addStringProperty("color", "#%06X".format(color and 0xFFFFFF))
        }
    }

    /** Hard braking, knocks and the button: where they happened, each with its letter. */
    fun showMarks(t: Timeline, list: List<Pair<Long, String>>) = marks.setGeoJson(
        FeatureCollection.fromFeatures(
            if (t.size == 0) emptyList() else list.map { (tMs, letter) ->
                var i = t.tMs.binarySearch(tMs)
                if (i < 0) i = (-i - 1).coerceAtMost(t.size - 1)
                pin(t.lat[i], t.lon[i], letter, PIN_MARK)
            },
        ),
    )

    fun showRange(t: Timeline, r: IntRange?) = range.setGeoJson(collectionOf(t, listOfNotNull(r)))

    fun showVideo(t: Timeline, parts: List<IntRange>) = video.setGeoJson(collectionOf(t, parts))

    private fun collectionOf(t: Timeline, parts: List<IntRange>): FeatureCollection {
        val out = ArrayList<Feature>()
        for (r in parts) {
            val a = r.first.coerceIn(0, max(0, t.size - 1))
            val b = r.last.coerceIn(a, max(a, t.size - 1))
            if (b <= a) continue
            val stride = max(1, (b - a) / 1500)
            val points = ArrayList<Point>()
            for (i in a until b step stride) points.add(Point.fromLngLat(t.path.lon[i], t.path.lat[i]))
            points.add(Point.fromLngLat(t.path.lon[b], t.path.lat[b]))
            out.add(Feature.fromGeometry(LineString.fromLngLats(points)))
        }
        return FeatureCollection.fromFeatures(out)
    }

    fun showCar(lat: Double, lon: Double, headingDeg: Double) {
        car.setGeoJson(
            Feature.fromGeometry(Point.fromLngLat(lon, lat)).also { it.addNumberProperty("bearing", if (headingDeg.isNaN()) 0.0 else headingDeg) },
        )
    }

    private fun lineOf(lat: DoubleArray, lon: DoubleArray) = LineString.fromLngLats(lat.indices.map { Point.fromLngLat(lon[it], lat[it]) })

    private companion object {
        val NOTHING: FeatureCollection = FeatureCollection.fromFeatures(emptyList<Feature>())
    }
}

/** Shows all of a trip. The map must have its size already. */
private fun fit(m: MapLibreMap, t: Timeline, edge: Int) {
    if (t.size == 0) return
    val south = t.lat.min()
    val north = t.lat.max()
    val west = t.lon.min()
    val east = t.lon.max()
    if (north - south < 3e-4 && east - west < 3e-4) {
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng((south + north) / 2, (west + east) / 2), 16.0))
    } else {
        m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), edge))
    }
}

/** Draws a finished trip on a map that is not part of a Compose screen. */
fun showTrip(view: MapView, timeline: Timeline) {
    val context = view.context
    val pieces = RouteColors.pieces(timeline, null)
    view.getMapAsync { m ->
        m.uiSettings.isCompassEnabled = false
        // Its button opens a dialog, which a window over other apps cannot do. The names are written below the map.
        m.uiSettings.isAttributionEnabled = false
        m.uiSettings.isLogoEnabled = false
        var drawn = false
        fun load(builder: Style.Builder) = m.setStyle(builder) { style ->
            drawn = true
            val l = TripLayers(style)
            l.showWhole(pieces)
            l.showStops(timeline, true)
        }
        load(MapLook.of(Prefs(context), isNight(context)).builder())
        // Without the map the route is still drawn, on an empty background.
        view.postDelayed({ if (!drawn) load(Style.Builder().fromJson(MapLook.EMPTY_STYLE)) }, if (isOnline(context)) 12_000L else 2_500L)
        view.post { fit(m, timeline, 60) }
    }
}

/**
 * The route of a journey on the map: coloured by speed, dashed lines across breaks, A and B pins,
 * numbered break pins, the car at the moment [axisMs] of the drive axis and an optional highlighted range.
 * The colours are worked out again for the part on screen whenever the map has been moved or zoomed.
 */
@Composable
fun RouteMap(
    timeline: Timeline,
    axisMs: State<Double>,
    range: IntRange?,
    showBreaks: Boolean,
    /** Stretches of the trip for which there is video. */
    video: List<IntRange>,
    /** Moments (GPS clock) and a letter for each. */
    marks: List<Pair<Long, String>>,
    modifier: Modifier = Modifier,
    onTapIndex: (Int) -> Unit,
) {
    val tapped by rememberUpdatedState(onTapIndex)
    val shownTimeline by rememberUpdatedState(timeline)
    var box by remember { mutableStateOf<MapBox?>(null) }
    val holder = rememberMapHolder { m ->
        m.addOnMapClickListener { p ->
            tapped(shownTimeline.nearestIndex(p.latitude, p.longitude))
            true
        }
        m.addOnCameraIdleListener {
            val b = m.projection.visibleRegion.latLngBounds
            box = MapBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
        }
    }
    val map = holder.map
    val layers = remember(holder.style) { holder.style?.let { TripLayers(it) } }

    LaunchedEffect(map, timeline) {
        val m = map ?: return@LaunchedEffect
        // The map knows its size only after the first layout.
        while (holder.view.width == 0) delay(30)
        fit(m, timeline, 90)
    }

    LaunchedEffect(layers, timeline) {
        val l = layers ?: return@LaunchedEffect
        l.showWhole(withContext(Dispatchers.Default) { RouteColors.pieces(timeline, null) })
        snapshotFlow { box }.conflate().collect { b ->
            val all = b == null || timeline.size == 0 ||
                (b.contains(timeline.lat.min(), timeline.lon.min()) && b.contains(timeline.lat.max(), timeline.lon.max()))
            l.showClose(
                if (b == null || all) emptyList()
                else withContext(Dispatchers.Default) { RouteColors.pieces(timeline, b.grown(0.15)) },
            )
            // During playback the map moves all the time; a few times a second is enough.
            delay(400)
        }
    }
    LaunchedEffect(layers, timeline, showBreaks) { layers?.showStops(timeline, showBreaks) }
    LaunchedEffect(layers, timeline, range) { layers?.showRange(timeline, range) }
    LaunchedEffect(layers, timeline, video) { layers?.showVideo(timeline, video) }
    LaunchedEffect(layers, timeline, marks) { layers?.showMarks(timeline, marks) }

    // The position changes on every screen frame during playback. It is read here and not in the
    // composition, so only the map is drawn again and the rest of the screen stays still.
    LaunchedEffect(layers, timeline) {
        val l = layers ?: return@LaunchedEffect
        if (timeline.size == 0) return@LaunchedEffect
        var first = true
        snapshotFlow { axisMs.value }.collect { at ->
            val pose = timeline.path.at(at)
            l.showCar(pose.lat, pose.lon, pose.headingDeg)
            if (!first) map?.let { keepInView(it, holder.view, pose.lat, pose.lon) }
            first = false
        }
    }

    MapFrame(holder, modifier.fillMaxSize())
}

/** Moves the map just enough to keep the car away from the edges, so the map glides along with it. */
private fun keepInView(m: MapLibreMap, view: MapView, lat: Double, lon: Double) {
    val w = view.width.toFloat()
    val h = view.height.toFloat()
    if (w == 0f || h == 0f) return
    val at = LatLng(lat, lon)
    val px = m.projection.toScreenLocation(at)
    val mx = w / 5
    val my = h / 5
    val dx = if (px.x < mx) px.x - mx else if (px.x > w - mx) px.x - (w - mx) else 0f
    val dy = if (px.y < my) px.y - my else if (px.y > h - my) px.y - (h - my) else 0f
    if (dx == 0f && dy == 0f) return
    // Far away (the slider was moved, or another trip part began): jump there instead.
    val to = if (hypot(dx, dy) > w) at else m.projection.fromScreenLocation(PointF(w / 2 + dx, h / 2 + dy))
    m.moveCamera(CameraUpdateFactory.newLatLng(to))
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
    val holder = rememberMapHolder { }
    val map = holder.map
    val layers = remember(holder.style) { holder.style?.let { TripLayers(it) } }
    val centred = remember { booleanArrayOf(false) }

    LaunchedEffect(layers, trailLat, trailLon) { layers?.showTrail(trailLat, trailLon) }

    LaunchedEffect(layers, map, lat, lon, headingDeg) {
        if (lat == null || lon == null) return@LaunchedEffect
        layers?.showCar(lat, lon, headingDeg ?: 0.0)
        val m = map ?: return@LaunchedEffect
        val camera = CameraPosition.Builder().target(LatLng(lat, lon))
        if (!centred[0]) {
            camera.zoom(15.5)
            centred[0] = true
            m.moveCamera(CameraUpdateFactory.newCameraPosition(camera.build()))
        } else {
            m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(lat, lon)), 900)
        }
    }

    MapFrame(holder, modifier.fillMaxSize())
}
