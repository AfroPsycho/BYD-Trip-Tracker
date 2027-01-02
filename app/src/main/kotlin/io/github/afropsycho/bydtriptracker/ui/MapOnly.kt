// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.nav.MapShortcuts
import io.github.afropsycho.bydtriptracker.nav.NavState
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.recorder.RecorderState

/** What the map was opened for, from the home screen: to search, or to look at a place. */
data class MapAsk(val search: Boolean, val place: Place?)

/** Nothing but the map, for a small window or half of the screen. Searching opens the whole map screen in its place. */
@Composable
fun MapOnlyScreen(ask: MapAsk?, onAsked: () -> Unit, onMenu: (() -> Unit)? = null) {
    val nav by Navigator.state.collectAsStateWithLifecycle()
    var full by remember { mutableStateOf<MapAsk?>(null) }
    LaunchedEffect(ask) {
        if (ask != null) {
            full = ask
            onAsked()
        }
    }
    val guided = nav.destination != null
    var before by remember { mutableStateOf(guided) }
    LaunchedEffect(guided) {
        // Guidance was started: back to the map.
        if (guided && !before) full = null
        before = guided
    }
    BackHandler(full != null) { full = null }
    val f = full
    if (f != null) {
        NavScreen(focusSearch = f.search, first = f.place, onMapOnly = { full = null })
    } else {
        CompactMap(nav, onSearch = { full = MapAsk(search = true, place = null) }, onDetails = { full = MapAsk(search = false, place = null) }, onMenu = onMenu)
    }
}

@Composable
private fun CompactMap(nav: NavState, onSearch: () -> Unit, onDetails: () -> Unit, onMenu: (() -> Unit)?) {
    val live by RecorderState.live.collectAsStateWithLifecycle()
    var following by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
        FollowMap(nav, carPose(nav, live), following, onMovedByHand = { following = false })
        Column(Modifier.align(Alignment.TopStart).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TurnStrip(nav)
            if (!following) SmallButton(stringResource(R.string.nav_my_position)) { following = true }
        }
        PlaceBar(nav, onSearch, onDetails, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 20.dp), onMenu)
    }
}

/** The navigation map with what the guidance knows on it. */
@Composable
internal fun FollowMap(nav: NavState, car: CarPose?, following: Boolean, onMovedByHand: () -> Unit, modifier: Modifier = Modifier) {
    NavMap(
        car = car,
        route = nav.route,
        alongM = nav.progress?.alongM ?: 0.0,
        driven = nav.driven,
        stops = nav.stops,
        firstStop = nav.stopsDone + 1,
        target = null,
        lookAt = null,
        guiding = nav.route != null,
        following = following,
        onMovedByHand = onMovedByHand,
        onTap = { _, _ -> },
        modifier = modifier.fillMaxSize(),
    )
}

/** The next turn in one line; nothing without guidance. */
@Composable
internal fun TurnStrip(nav: NavState, modifier: Modifier = Modifier, back: Color = AppColors.Panel, text: Color = AppColors.Text, accent: Color = AppColors.Accent) {
    if (nav.destination == null) return
    val p = nav.progress
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(back.copy(alpha = 0.92f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val next = p?.next
        when {
            nav.rerouting -> Text(stringResource(R.string.nav_rerouting), fontSize = 17.sp, color = text)
            nav.route == null -> Text(stringResource(if (nav.problem != null) R.string.map_no_route else R.string.nav_calculating), fontSize = 17.sp, color = text)
            p != null && next != null -> {
                ManeuverArrow(next.maneuver, accent, Modifier.size(44.dp))
                Column {
                    Text(navDistance(p.nextInM), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = text, maxLines = 1)
                    if (next.road.isNotEmpty()) Text(next.road, fontSize = 14.sp, color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            else -> Text(nav.destination?.name ?: "", fontSize = 17.sp, color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** What is left of the way: "12 min · 8.4 km · 14:35". */
@Composable
internal fun timeLeft(nav: NavState): String? = nav.progress?.let {
    Fmt.minutes((it.remainingS * 1000).toLong()) + " · " + navDistance(it.remainingM) + " · " +
        Fmt.timeOfDay(System.currentTimeMillis() + (it.remainingS * 1000).toLong())
}

/** Search and the saved places; during guidance what is left of it, and a button to end it. */
@Composable
internal fun PlaceBar(nav: NavState, onSearch: () -> Unit, onDetails: () -> Unit, modifier: Modifier = Modifier, onMenu: (() -> Unit)? = null) {
    val context = LocalContext.current
    val book = rememberPlaces()
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onMenu != null) SmallButton(stringResource(R.string.map_menu), onClick = onMenu)
        if (nav.destination != null) {
            SmallButton(timeLeft(nav) ?: nav.destination?.name ?: "", onClick = onDetails)
            SmallButton(stringResource(R.string.nav_end), colour = AppColors.Danger) { Navigator.stop() }
        } else {
            SmallButton(stringResource(R.string.nav_search_go), colour = AppColors.Accent, onClick = onSearch)
            for (p in MapShortcuts.ordered(book)) SmallButton(p.name) { Navigator.start(context, listOf(p.toPlace())) }
        }
    }
}

@Composable
internal fun SmallButton(label: String, colour: Color = AppColors.Text, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.Panel.copy(alpha = 0.92f))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colour, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
