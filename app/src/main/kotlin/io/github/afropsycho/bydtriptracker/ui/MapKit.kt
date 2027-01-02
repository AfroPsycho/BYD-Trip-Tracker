// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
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
import io.github.afropsycho.bydtriptracker.core.nav.Json
import io.github.afropsycho.bydtriptracker.maps.MapFiles
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory

/** What a map is drawn from, and who must be named for it. Every map of the app uses the same one. */
class MapLook(val uri: String?, val json: String?, val credit: String) {
    fun builder(): Style.Builder = if (uri != null) Style.Builder().fromUri(uri) else Style.Builder().fromJson(json ?: EMPTY_STYLE)

    companion object {
        const val DAY_STYLE = "https://tiles.openfreemap.org/styles/liberty"
        const val NIGHT_STYLE = "https://tiles.openfreemap.org/styles/dark"

        /** Shown when the map itself cannot be loaded, so that the route and the car are still there. */
        const val EMPTY_STYLE =
            """{"version":8,"sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#0F1418"}}]}"""

        fun of(prefs: Prefs, dark: Boolean): MapLook {
            val own = prefs.tileUrl
            return when {
                own.contains("{z}") && own.contains("{x}") && own.contains("{y}") ->
                    MapLook(null, raster(own, 256), prefs.tileAttribution.ifEmpty { "© OpenStreetMap" })
                prefs.tomTomMap && prefs.tomTomKey.isNotEmpty() ->
                    MapLook(
                        null,
                        raster("https://api.tomtom.com/map/1/tile/basic/main/{z}/{x}/{y}.png?tileSize=512&key=${prefs.tomTomKey}", 512),
                        "© TomTom",
                    )
                else -> MapLook(if (dark) NIGHT_STYLE else DAY_STYLE, null, "OpenFreeMap © OpenMapTiles · © OpenStreetMap")
            }
        }

        private fun raster(url: String, size: Int) =
            """{"version":8,"sources":{"t":{"type":"raster","tileSize":$size,"maxzoom":19,"tiles":[${Json.quote(url)}]}},""" +
                """"layers":[{"id":"t","type":"raster","source":"t"}]}"""
    }
}

/** Main thread only. [inWindow]: for a map in a window over other apps, which has no surface of its own. */
fun newMapView(context: Context, inWindow: Boolean = false): MapView {
    val app = context.applicationContext
    MapLibre.getInstance(app)
    MapFiles.install(app)
    return if (inWindow) MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)) else MapView(context)
}

fun isNight(context: Context): Boolean = Prefs(context).theme != "light" &&
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** Where a map is shown, when that is not simply a screen of the app. */
data class MapPlace(
    /** Null: as the system is. */
    val dark: Boolean? = null,
    /** In a window over other apps, which has no surface of its own. */
    val texture: Boolean = false,
    /** Fewer pictures a second than the screen can show, where nobody looks closely. */
    val fps: Int? = null,
    /** Roads that stand out more on the dark map, for a short look from further away. */
    val clearRoads: Boolean = false,
)

val LocalMapPlace = staticCompositionLocalOf { MapPlace() }

/** A map inside a Compose screen, with its style once that has loaded. */
internal class MapHolder(val view: MapView, val look: MapLook) {
    var map by mutableStateOf<MapLibreMap?>(null)

    /** Null while a style is being loaded. */
    var style by mutableStateOf<Style?>(null)

    /** Whether the map itself is there, and not only the empty background. */
    var shown by mutableStateOf(false)
    var online by mutableStateOf(true)
}

@Composable
internal fun rememberMapHolder(onMap: (MapLibreMap) -> Unit): MapHolder {
    val context = LocalContext.current
    val place = LocalMapPlace.current
    val dark = place.dark ?: isSystemInDarkTheme()
    val holder = remember(dark) { MapHolder(newMapView(context, place.texture), MapLook.of(Prefs(context), dark)) }
    val online = rememberOnline()
    holder.online = online

    MapLibreLifecycle(holder.view)

    DisposableEffect(holder) {
        var open = true
        holder.view.getMapAsync { m ->
            if (!open) return@getMapAsync
            m.uiSettings.isCompassEnabled = false
            place.fps?.let { holder.view.setMaximumFps(it) }
            m.cameraPosition = CameraPosition.Builder().target(LatLng(39.0, 35.0)).zoom(5.0).build()
            onMap(m)
            holder.map = m
        }
        onDispose { open = false }
    }

    // Loads the map, and keeps trying while it does not come, for example without internet at the start.
    LaunchedEffect(holder, holder.map, online) {
        val m = holder.map ?: return@LaunchedEffect
        holder.shown = false
        fun load(builder: Style.Builder, real: Boolean) {
            holder.style = null
            m.setStyle(builder) { style ->
                if (place.clearRoads) lightenRoads(style)
                holder.style = style
                holder.shown = real
            }
        }
        while (!holder.shown) {
            if (online || holder.look.uri == null || MapFiles.hasStyle(context, holder.look.uri)) {
                load(holder.look.builder(), true)
                delay(LOAD_WAIT_MS)
            }
            if (!holder.shown) {
                load(Style.Builder().fromJson(MapLook.EMPTY_STYLE), false)
                delay(LOAD_AGAIN_MS)
            }
        }
    }
    return holder
}

private fun lightenRoads(style: Style) {
    for (l in style.layers) {
        if (l !is LineLayer || l.sourceLayer != "transportation" || "casing" in l.id) continue
        val big = "motorway" in l.id || "major" in l.id
        l.setProperties(PropertyFactory.lineColor(if (big) "#6B7A87" else "#3E4952"))
    }
}

/** The map with the names of its makers, and a note when it cannot be loaded. */
@Composable
internal fun MapFrame(holder: MapHolder, modifier: Modifier) {
    Box(modifier) {
        AndroidView(factory = { holder.view }, modifier = Modifier.fillMaxSize())
        Text(
            holder.look.credit, fontSize = 11.sp, color = AppColors.Muted,
            modifier = Modifier.align(Alignment.BottomEnd).background(AppColors.Bg.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (!holder.shown && !holder.online) {
            Text(
                stringResource(R.string.map_offline), fontSize = 15.sp, color = AppColors.Warn,
                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp).background(AppColors.PanelHigh).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

private const val LOAD_WAIT_MS = 25_000L
private const val LOAD_AGAIN_MS = 15_000L

internal val PIN_START = Color.rgb(40, 160, 100)
internal val PIN_END = Color.rgb(220, 70, 75)
internal val PIN_STOP = Color.rgb(214, 118, 20)
internal val PIN_MARK = Color.rgb(214, 84, 20)
internal val PIN_BREAK = Color.rgb(120, 130, 140)

/** A round pin with a letter or a number. */
internal fun pinBitmap(label: String, color: Int): Bitmap {
    val n = 56
    val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = Color.WHITE
    c.drawCircle(n / 2f, n / 2f, n / 2f, paint)
    paint.color = color
    c.drawCircle(n / 2f, n / 2f, n / 2f - 5f, paint)
    paint.color = Color.WHITE
    paint.textSize = 28f
    paint.isFakeBoldText = true
    paint.textAlign = Paint.Align.CENTER
    c.drawText(label, n / 2f, n / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return b
}

/** The car: an arrow that points up. */
internal fun arrowBitmap(size: Int = 84): Bitmap {
    val n = size
    val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val path = Path().apply {
        moveTo(n * 0.5f, n * 0.08f)
        lineTo(n * 0.84f, n * 0.88f)
        lineTo(n * 0.5f, n * 0.7f)
        lineTo(n * 0.16f, n * 0.88f)
        close()
    }
    val c = Canvas(b)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = Color.rgb(61, 220, 151)
    c.drawPath(path, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = n * 0.06f
    paint.color = Color.WHITE
    paint.strokeJoin = Paint.Join.ROUND
    c.drawPath(path, paint)
    return b
}

/** MapLibre wants every step of the screen's life passed on, and the closing ones also when the map goes away earlier. */
@Composable
private fun MapLibreLifecycle(view: MapView) {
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
                    if (!resumed) view.onResume()
                    resumed = true
                }
                Lifecycle.Event.ON_STOP -> {
                    // Not at ON_PAUSE: in a split screen the half that was not touched last is paused, but still seen.
                    if (resumed) view.onPause()
                    resumed = false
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
