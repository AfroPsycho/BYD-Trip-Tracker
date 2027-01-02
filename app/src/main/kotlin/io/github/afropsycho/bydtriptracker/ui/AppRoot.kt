// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.data.Repository

private const val LIVE = "live"
private const val NAV = "nav"
private const val TRIPS = "trips"
private const val VIDEO = "video"
private const val CAR = "car"
private const val STATS = "stats"
private const val CHARGES = "charges"
private const val DIAG = "diag"
private const val SETTINGS = "settings"
private const val ABOUT = "about"
private const val DETAIL = "detail/"
private const val SMALL_DP = 760

@Composable
fun AppRoot(
    openJourney: Long?,
    onJourneyOpened: () -> Unit,
    openMap: Boolean,
    onMapOpened: () -> Unit,
    permissionGranted: Boolean,
    onRequestPermission: () -> Unit,
    onLanguageChanged: () -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { Repository(context) }
    var route by rememberSaveable { mutableStateOf(LIVE) }

    LaunchedEffect(openJourney) {
        if (openJourney != null) {
            route = DETAIL + openJourney
            onJourneyOpened()
        }
    }

    LaunchedEffect(openMap) {
        if (openMap) {
            route = NAV
            onMapOpened()
        }
    }

    // In half of a split screen the app is a map first; the menu is one tap away.
    val small = LocalConfiguration.current.screenWidthDp < SMALL_DP
    LaunchedEffect(small) { if (small && !route.startsWith(DETAIL)) route = NAV }
    if (small && route == NAV) {
        MapOnlyScreen(null, {}, onMenu = { route = LIVE })
        return
    }

    val items = listOf(
        LIVE to R.string.nav_live,
        NAV to R.string.nav_map,
        TRIPS to R.string.nav_trips,
        VIDEO to R.string.nav_video,
        STATS to R.string.nav_stats,
        CHARGES to R.string.nav_charges,
        CAR to R.string.nav_car,
        SETTINGS to R.string.nav_settings,
        ABOUT to R.string.nav_about,
    )
    var fullScreen by remember { mutableStateOf(false) }
    val highlighted = if (route.startsWith(DETAIL)) TRIPS else if (route == DIAG) SETTINGS else route

    Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!fullScreen) Column(
            Modifier.width(132.dp).fillMaxHeight().background(AppColors.Panel).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for ((r, label) in items) {
                RailItem(stringResource(label), highlighted == r) { route = r }
            }
            Box(Modifier.weight(1f))
            LanguageSwitch(onLanguageChanged)
        }

        Box(Modifier.weight(1f).fillMaxHeight()) {
            val detailId = if (route.startsWith(DETAIL)) route.removePrefix(DETAIL).toLongOrNull() else null
            when {
                route == NAV -> NavScreen()
                route == TRIPS -> TripsScreen(repo) { route = DETAIL + it }
                detailId != null -> DetailScreen(repo, detailId, { fullScreen = it }) { route = TRIPS }
                route == STATS -> StatsScreen(repo) { route = DETAIL + it }
                route == CHARGES -> ChargesScreen(repo)
                route == VIDEO -> VideoScreen()
                route == CAR -> CarScreen(repo)
                route == DIAG -> Column(Modifier.fillMaxSize()) {
                    BigOutlinedButton(stringResource(R.string.btn_back), { route = SETTINGS }, Modifier.padding(start = 12.dp, top = 12.dp))
                    DiagnosticsScreen()
                }
                route == SETTINGS -> SettingsScreen(onLanguageChanged) { route = DIAG }
                route == ABOUT -> AboutScreen()
                else -> LiveScreen(permissionGranted, onRequestPermission)
            }
        }
    }
}

@Composable
private fun RailItem(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else AppColors.Panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** TR and EN, always one tap away. */
@Composable
private fun LanguageSwitch(onChanged: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val current = LocaleHelper.resolve(prefs.language).language
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((code, label) in listOf("tr" to "TR", "en" to "EN")) {
            val sel = current == code
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (sel) MaterialTheme.colorScheme.primary else AppColors.PanelHigh)
                    .clickable {
                        if (!sel) {
                            prefs.language = code
                            onChanged()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, fontWeight = FontWeight.Bold,
                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
