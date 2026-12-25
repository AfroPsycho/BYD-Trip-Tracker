// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.NavRoute
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.RouteLine
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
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

/** Where the car is drawn. */
data class CarPose(val lat: Double, val lon: Double, val headingDeg: Double, val speedKmh: Double)

private const val ROUTE = "nav-route"
private const val DRIVEN = "nav-driven"
private const val DRIVEN_NOW = "nav-driven-now"
private const val TARGET = "nav-target"
private const val STOPS = "nav-stops"
private const val CAR = "nav-car"

private const val DAY_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val NIGHT_STYLE = "https://tiles.openfreemap.org/styles/dark"

/** Shown when the map itself cannot be loaded, so that the route and the car are still there. */
private const val EMPTY_STYLE =
    """{"version":8,"sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#0F1418"}}]}"""

private fun tomTomStyle(key: String) =
    """{"version":8,"sources":{"t":{"type":"raster","tileSize":512,"maxzoom":22,"attribution":"© TomTom","tiles":""" +
        """["https://api.tomtom.com/map/1/tile/basic/main/{z}/{x}/{y}.png?tileSize=512&key=$key"]}},""" +
        """"layers":[{"id":"t","type":"raster","source":"t"}]}"""

/** The map with our own layers on it. */
private class Layers(private val style: Style) {
    private val route = GeoJsonSource(ROUTE)
    private val driven = GeoJsonSource(DRIVEN)
    private val drivenNow = GeoJsonSource(DRIVEN_NOW)
    private val target = GeoJsonSource(TARGET)
    private val stops = GeoJsonSource(STOPS)
    private val car = GeoJsonSource(CAR)

    init {
        style.addImage(CAR, arrowBitmap())
        style.addSource(route)
        style.addSource(driven)
        style.addSource(drivenNow)
        style.addSource(target)
        style.addSource(stops)
        style.addSource(car)
        style.addLayer(line("nav-route-edge", ROUTE, 15f, "#0B4F8A"))
        style.addLayer(line("nav-route-line", ROUTE, 10f, "#2F9BFF"))
        // Over the blue, so that only the part ahead stays blue.
        style.addLayer(line(DRIVEN, DRIVEN, 15f, "#A3ABB2"))
        style.addLayer(line(DRIVEN_NOW, DRIVEN_NOW, 15f, "#A3ABB2"))
        style.addLayer(
            CircleLayer(TARGET, TARGET).withProperties(
                PropertyFactory.circleRadius(11f),
                PropertyFactory.circleColor("#DC464B"),
                PropertyFactory.circleStrokeWidth(4f),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
            ),
        )
        // Coloured rings below the pictures: the car and the stops can be found even where a driver draws no pictures.
        style.addLayer(
            CircleLayer("nav-stops-ring", STOPS).withProperties(
                PropertyFactory.circleRadius(22f),
                PropertyFactory.circlePitchScale(Property.CIRCLE_PITCH_SCALE_VIEWPORT),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
            ),
        )
        style.addLayer(
            CircleLayer("nav-car-ring", CAR).withProperties(
                PropertyFactory.circleRadius(30f),
                PropertyFactory.circlePitchScale(Property.CIRCLE_PITCH_SCALE_VIEWPORT),
                PropertyFactory.circleColor("#12A06A"),
                PropertyFactory.circleOpacity(0.35f),
                PropertyFactory.circleStrokeWidth(2f),
                PropertyFactory.circleStrokeColor("#12A06A"),
            ),
        )
        style.addLayer(
            SymbolLayer(STOPS, STOPS).withProperties(
                PropertyFactory.iconImage(Expression.get("image")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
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

    private fun line(id: String, source: String, width: Float, color: String) = LineLayer(id, source).withProperties(
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineColor(color),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )

    fun show(r: NavRoute?) {
        if (r == null) {
            route.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        } else {
            route.setGeoJson(LineString.fromLngLats(r.lat.indices.map { Point.fromLngLat(r.lon[it], r.lat[it]) }))
        }
    }

    private var drivenRoute: NavRoute? = null
    private var drivenBefore: List<RouteLine> = emptyList()
    private var drivenTo = 0.0

    /**
     * Greys out what lies behind the car. The long part is drawn again only every few kilometres,
     * and the short rest of it with every position.
     */
    fun showDriven(r: NavRoute?, alongM: Double, before: List<RouteLine>) {
        if (r !== drivenRoute || before !== drivenBefore || alongM < drivenTo || alongM - drivenTo > DRIVEN_STEP_M) {
            drivenRoute = r
            drivenBefore = before
            drivenTo = if (r == null) 0.0 else alongM
            val lines = if (r == null || alongM <= 0) before else before + r.part(0.0, alongM)
            driven.setGeoJson(FeatureCollection.fromFeatures(lines.map { Feature.fromGeometry(lineString(it)) }))
        }
        if (r == null || alongM <= drivenTo) {
            drivenNow.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        } else {
            drivenNow.setGeoJson(lineString(r.part(drivenTo, alongM)))
        }
    }

    private fun lineString(l: RouteLine) = LineString.fromLngLats(l.lat.indices.map { Point.fromLngLat(l.lon[it], l.lat[it]) })

    fun show(p: Place?) {
        if (p == null) {
            target.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        } else {
            target.setGeoJson(Point.fromLngLat(p.lon, p.lat))
        }
    }

    private val images = HashSet<String>()

    /** Numbered from [first]; the destination is red, the stops before it are orange. */
    fun show(places: List<Place>, first: Int) {
        stops.setGeoJson(
            FeatureCollection.fromFeatures(
                places.mapIndexed { i, p ->
                    val last = i == places.lastIndex
                    val name = "stop-${first + i}-$last"
                    if (images.add(name)) style.addImage(name, numberBitmap(first + i, last))
                    Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).also {
                        it.addStringProperty("image", name)
                        it.addStringProperty("color", if (last) "#DC464B" else "#D67614")
                    }
                },
            ),
        )
    }

    private fun numberBitmap(number: Int, last: Boolean): Bitmap {
        val n = 56
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
        c.drawCircle(n / 2f, n / 2f, n / 2f, paint)
        paint.color = if (last) android.graphics.Color.rgb(220, 70, 75) else android.graphics.Color.rgb(214, 118, 20)
        c.drawCircle(n / 2f, n / 2f, n / 2f - 5f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 28f
        paint.isFakeBoldText = true
        paint.textAlign = Paint.Align.CENTER
        c.drawText(number.toString(), n / 2f, n / 2f - (paint.ascent() + paint.descent()) / 2, paint)
        return b
    }

    fun show(c: CarPose) {
        val f = Feature.fromGeometry(Point.fromLngLat(c.lon, c.lat))
        f.addNumberProperty("bearing", c.headingDeg)
        car.setGeoJson(f)
    }

    private fun arrowBitmap(): Bitmap {
        val n = 84
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val path = Path().apply {
            moveTo(n * 0.5f, n * 0.08f)
            lineTo(n * 0.84f, n * 0.88f)
            lineTo(n * 0.5f, n * 0.7f)
            lineTo(n * 0.16f, n * 0.88f)
            close()
        }
        val c = Canvas(b)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(61, 220, 151) }
        c.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = android.graphics.Color.WHITE
        paint.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, paint)
        return b
    }
}

/**
 * The navigation map. While [following], it keeps the car in view: north up normally, and turned
 * into the direction of travel when [guiding]. Moving the map by hand calls [onMovedByHand].
 */
@Composable
fun NavMap(
    car: CarPose?,
    route: NavRoute?,
    /** How much of [route] is behind the car, and what was driven of the routes before it. */
    alongM: Double,
    driven: List<RouteLine>,
    /** The stops ahead with the destination last, and the number of the first. */
    stops: List<Place>,
    firstStop: Int,
    /** A place that was picked but is not part of the route. */
    target: Place?,
    /** A search result to look at, when the map is not following the car. */
    lookAt: Place?,
    guiding: Boolean,
    following: Boolean,
    onMovedByHand: () -> Unit,
    onTap: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val prefs = remember { Prefs(context) }
    val tomTomMap = remember { prefs.tomTomMap && prefs.tomTomKey.isNotEmpty() }
    val view = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context)
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var layers by remember { mutableStateOf<Layers?>(null) }
    var mapShown by remember { mutableStateOf(false) }
    val online = rememberOnline()
    val tap by rememberUpdatedState(onTap)
    val moved by rememberUpdatedState(onMovedByHand)

    NavMapLifecycle(view)

    DisposableEffect(view) {
        var open = true
        view.getMapAsync { m ->
            if (!open) return@getMapAsync
            m.uiSettings.isCompassEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(39.0, 35.0)).zoom(5.0).build()
            m.addOnMapClickListener { p ->
                tap(p.latitude, p.longitude)
                true
            }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved()
            }
            map = m
        }
        onDispose { open = false }
    }

    // Loads the map, and keeps trying while it does not come, for example without internet at the start.
    LaunchedEffect(map, dark, online) {
        val m = map ?: return@LaunchedEffect
        mapShown = false
        fun load(builder: Style.Builder, real: Boolean) {
            layers = null
            m.setStyle(builder) { style ->
                layers = Layers(style)
                mapShown = real
            }
        }
        while (!mapShown) {
            load(
                when {
                    tomTomMap -> Style.Builder().fromJson(tomTomStyle(prefs.tomTomKey))
                    dark -> Style.Builder().fromUri(NIGHT_STYLE)
                    else -> Style.Builder().fromUri(DAY_STYLE)
                },
                true,
            )
            delay(LOAD_WAIT_MS)
            if (!mapShown) {
                load(Style.Builder().fromJson(EMPTY_STYLE), false)
                delay(LOAD_AGAIN_MS)
            }
        }
    }

    LaunchedEffect(layers, route) { layers?.show(route) }
    LaunchedEffect(layers, route, alongM, driven) { layers?.showDriven(route, alongM, driven) }
    LaunchedEffect(layers, target) { layers?.show(target) }
    LaunchedEffect(layers, stops, firstStop) { layers?.show(stops, firstStop) }

    LaunchedEffect(map, lookAt) {
        val p = lookAt ?: return@LaunchedEffect
        map?.easeCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(15.0).bearing(0.0).tilt(0.0).padding(0.0, 0.0, 0.0, 0.0).build(),
            ),
            800,
        )
    }

    // Positions come once a second; in between the car glides from one to the next, and the map with it.
    val shown = remember { arrayOfNulls<CarPose>(1) }
    LaunchedEffect(layers, car, following, guiding) {
        val l = layers ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        val to = car ?: return@LaunchedEffect
        val from = shown[0]?.takeIf { Math.abs(it.lat - to.lat) < 0.005 && Math.abs(it.lon - to.lon) < 0.005 } ?: to
        val camera = m.cameraPosition
        val begin = camera.target ?: LatLng(to.lat, to.lon)
        val zoom = if (guiding) guidingZoom(to.speedKmh) else maxOf(camera.zoom, 15.0)
        val bearing = if (guiding) to.headingDeg else 0.0
        val tilt = if (guiding) 45.0 else 0.0
        val glide = shown[0] != null && begin.distanceTo(LatLng(from.lat, from.lon)) < 3_000
        val start = withFrameNanos { it }
        while (true) {
            val t = if (glide) (withFrameNanos { it } - start) / 1e9 else 1.0
            val u = t.coerceIn(0.0, 1.0)
            val pose = CarPose(
                from.lat + (to.lat - from.lat) * u,
                from.lon + (to.lon - from.lon) * u,
                turned(from.headingDeg, to.headingDeg, u),
                to.speedKmh,
            )
            shown[0] = pose
            l.show(pose)
            if (following) {
                m.moveCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(
                                LatLng(
                                    begin.latitude + (pose.lat - begin.latitude) * u,
                                    begin.longitude + (pose.lon - begin.longitude) * u,
                                ),
                            )
                            .zoom(camera.zoom + (zoom - camera.zoom) * u)
                            .bearing(turned(camera.bearing, bearing, u))
                            .tilt(camera.tilt + (tilt - camera.tilt) * u)
                            // Room above the car, to see what comes.
                            .padding(0.0, if (guiding) view.height * 0.4 else 0.0, 0.0, 0.0)
                            .build(),
                    ),
                )
            }
            if (u >= 1.0) break
        }
    }

    Box(modifier) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        Text(
            if (tomTomMap) "© TomTom" else "OpenFreeMap © OpenMapTiles · © OpenStreetMap",
            fontSize = 11.sp, color = AppColors.Muted,
            modifier = Modifier.align(Alignment.BottomEnd).background(AppColors.Bg.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (!mapShown && !online) {
            Text(
                stringResource(R.string.map_offline), fontSize = 15.sp, color = AppColors.Warn,
                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp).background(AppColors.PanelHigh).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

private const val LOAD_WAIT_MS = 25_000L
private const val DRIVEN_STEP_M = 2_000.0
private const val LOAD_AGAIN_MS = 15_000L

/** Closer in town, further out on the motorway. */
private fun guidingZoom(kmh: Double): Double = when {
    kmh < 40 -> 17.0
    kmh < 70 -> 16.3
    kmh < 100 -> 15.6
    else -> 14.8
}

/** From one direction to another the short way round. */
private fun turned(from: Double, to: Double, u: Double): Double {
    val d = ((to - from) % 360 + 540) % 360 - 180
    return (from + d * u + 360) % 360
}

/** MapLibre wants every step of the screen's life passed on, and the closing ones also when the map goes away earlier. */
@Composable
private fun NavMapLifecycle(view: MapView) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, view) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> view.onCreate(null)
                Lifecycle.Event.ON_START -> {
                    started = true
                    view.onStart()
                }
                Lifecycle.Event.ON_RESUME -> {
                    resumed = true
                    view.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    resumed = false
                    view.onPause()
                }
                Lifecycle.Event.ON_STOP -> {
                    started = false
                    view.onStop()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }
}
