// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.MapBox
import io.github.afropsycho.bydtriptracker.core.offline.PackIndex
import io.github.afropsycho.bydtriptracker.core.offline.Tiles
import io.github.afropsycho.bydtriptracker.offline.Installed
import io.github.afropsycho.bydtriptracker.offline.PackProgress
import io.github.afropsycho.bydtriptracker.offline.PackState
import io.github.afropsycho.bydtriptracker.offline.PackStore
import io.github.afropsycho.bydtriptracker.recorder.RecorderState
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng

/** Maps, places and road data for use without internet: what there is, how big it is, and what is on the device. */
@Composable
fun OfflineScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }
    val index by PackStore.index.collectAsStateWithLifecycle()
    val progress by PackStore.progress.collectAsStateWithLifecycle()
    val installed by PackStore.installed.collectAsStateWithLifecycle()
    var wifiOnly by remember { mutableStateOf(prefs.offlineWifiOnly) }
    var failed by remember { mutableStateOf(false) }
    val free = remember(installed, progress.size) { PackStore.freeBytes(context) }

    LaunchedEffect(Unit) { failed = !PackStore.loadIndex(context) }

    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigOutlinedButton(stringResource(R.string.btn_back), onBack)
                    Text(stringResource(R.string.offline_title), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }
            item {
                Panel(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.offline_hint), fontSize = 13.sp, color = AppColors.Muted)
                    Text(stringResource(R.string.offline_free, size(free)), fontSize = 15.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.offline_wifi), Modifier.weight(1f), fontSize = 15.sp)
                        Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it; prefs.offlineWifiOnly = it })
                    }
                    if (failed) {
                        Text(stringResource(R.string.offline_no_list), fontSize = 14.sp, color = AppColors.Warn)
                        BigOutlinedButton(stringResource(R.string.offline_again), { scope.launch { failed = !PackStore.loadIndex(context) } })
                    }
                }
            }
            val i = index
            if (i != null) {
                item { PackRow(stringResource(R.string.offline_all_map), stringResource(R.string.offline_all_map_hint), PackIndex.ALL_MAP, i, progress, installed) }
                item { PackRow(stringResource(R.string.offline_search), stringResource(R.string.offline_search_hint), PackIndex.SEARCH, i, progress, installed) }
                item { PackRow(stringResource(R.string.offline_route), stringResource(R.string.offline_route_hint), PackIndex.ROUTE, i, progress, installed) }
            }
            val areas = installed.filter { it.name.startsWith("area-") }
            val coming = progress.keys.filter { it.startsWith("area-") }
            if (areas.isNotEmpty() || coming.isNotEmpty()) item { Text(stringResource(R.string.offline_areas), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            items(coming) { name -> Line(stringResource(R.string.offline_area_name), "", name, null, null, progress[name], null) }
            items(areas) { a -> Line(a.title.ifEmpty { stringResource(R.string.offline_area_name) }, "", a.name, null, null, null, a) }
            if (i != null) {
                item { Text(stringResource(R.string.offline_provinces), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                items(i.provinces) { p -> PackRow(p.name, "", p.file, i, progress, installed) }
            }
        }
        AreaMap(index, Modifier.weight(1f).fillMaxHeight())
    }
}

/** A size the way people say it. */
internal fun size(bytes: Long): String = if (bytes >= 1_000_000_000) Fmt.num(bytes / 1e9) + " GB" else Fmt.num(bytes / 1e6, 0) + " MB"

@Composable
private fun PackRow(title: String, hint: String, name: String, index: PackIndex, progress: Map<String, PackProgress>, installed: List<Installed>) {
    val f = index.files[name] ?: return
    Line(title, hint, name, f.bytes, f.date, progress[name], installed.firstOrNull { it.name == name })
}

@Composable
private fun Line(title: String, hint: String, name: String, bytes: Long?, date: String?, p: PackProgress?, have: Installed?) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.Panel).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                if (hint.isNotEmpty()) Text(hint, fontSize = 13.sp, color = AppColors.Muted)
                val about = when {
                    p != null -> stateText(p)
                    have != null -> stringResource(R.string.offline_have, have.date, size(have.bytes))
                    bytes != null -> size(bytes) + (date?.let { "  ·  $it" } ?: "")
                    else -> ""
                }
                Text(
                    about, fontSize = 13.sp,
                    color = if (p != null && p.state != PackState.LOADING) AppColors.Warn else if (have != null) AppColors.Accent else AppColors.Muted,
                )
            }
            when {
                p != null -> {
                    if (p.state == PackState.FAILED || p.state == PackState.NO_ROOM) {
                        BigOutlinedButton(stringResource(R.string.offline_again), {
                            PackStore.cancel(context, name, forget = false)
                            PackStore.get(context, name)
                        })
                    }
                    BigOutlinedButton(stringResource(R.string.btn_cancel), { PackStore.cancel(context, name, forget = true) })
                }
                have != null -> {
                    if (date != null && date > have.date) BigButton(stringResource(R.string.offline_update), { PackStore.get(context, name) })
                    BigOutlinedButton(stringResource(R.string.btn_delete), { PackStore.remove(context, name) })
                }
                else -> BigButton(stringResource(R.string.offline_get), { PackStore.get(context, name) })
            }
        }
        if (p != null && p.of > 0) LinearProgressIndicator(progress = { (p.done.toDouble() / p.of).toFloat() }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun stateText(p: PackProgress): String = when (p.state) {
    PackState.WAITING -> stringResource(R.string.offline_waiting)
    PackState.NO_NETWORK -> stringResource(R.string.offline_no_network)
    PackState.NO_WIFI -> stringResource(R.string.offline_no_wifi)
    PackState.LOADING -> if (p.of > 100_000) size(p.done) + " / " + size(p.of) else "${p.done} / ${p.of}"
    PackState.CHECKING -> stringResource(R.string.offline_checking)
    PackState.NO_ROOM -> stringResource(R.string.offline_no_room)
    PackState.FAILED -> stringResource(R.string.offline_failed)
}

/** Move the map to an area and download just that. */
@Composable
private fun AreaMap(index: PackIndex?, modifier: Modifier) {
    val context = LocalContext.current
    val live by RecorderState.live.collectAsStateWithLifecycle()
    var box by remember { mutableStateOf<MapBox?>(null) }
    val holder = rememberMapHolder { m ->
        m.addOnCameraIdleListener {
            val b = m.projection.visibleRegion.latLngBounds
            box = MapBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
        }
        val lat = live.lat
        val lon = live.lon
        if (lat != null && lon != null) m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 11.0))
    }
    Box(modifier.clip(RoundedCornerShape(12.dp))) {
        MapFrame(holder, Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomStart).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.Panel).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val b = box
            // Only the map that is downloaded can be looked at in pieces; other tile servers do not allow it.
            val depth = b?.let { Tiles.depthFor(it, PackStore.AREA_MOST_TILES) }
            if (holder.look.uri == null) {
                Text(stringResource(R.string.offline_area_other), fontSize = 14.sp, color = AppColors.Warn)
            } else if (b != null && depth != null) {
                Text(stringResource(R.string.offline_area_size, Tiles.count(b, depth), depth), fontSize = 14.sp)
                val lat = (b.south + b.north) / 2
                val lon = (b.west + b.east) / 2
                BigButton(stringResource(R.string.offline_area_get), {
                    val near = index?.provinces?.filter { it.box?.contains(lat, lon) == true }?.minByOrNull { p ->
                        p.box?.let { (it.north - it.south) * (it.east - it.west) } ?: 99.0
                    }
                    PackStore.getArea(context, b, near?.name ?: "")
                })
            } else {
                Text(stringResource(R.string.offline_area_wide), fontSize = 14.sp, color = AppColors.Warn)
            }
        }
    }
}
