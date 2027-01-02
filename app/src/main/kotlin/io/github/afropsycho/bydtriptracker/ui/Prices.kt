// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.core.BatteryPrice
import io.github.afropsycho.bydtriptracker.core.Charge
import io.github.afropsycho.bydtriptracker.core.Cost
import io.github.afropsycho.bydtriptracker.core.nav.PlaceBook
import io.github.afropsycho.bydtriptracker.core.nav.PlaceNames
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.RefillStop
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.nav.PlaceStore

/** This close to a saved place, the car is at it. */
const val AT_PLACE_M = 200.0

/** The name to show for where a drive began or ended: a saved place, else the street. Null when neither is known. */
fun PlaceBook.nameAt(lat: Double, lon: Double, street: String?): String? = near(lat, lon, AT_PLACE_M)?.name ?: street?.takeIf { it.isNotEmpty() }

/** "Home → Main Street", or null when neither end is known. */
fun PlaceBook.fromTo(j: JourneyItem): String? {
    val a = j.segments.first().let { nameAt(it.startLat, it.startLon, it.startPlace) }
    val b = if (j.isOpen) null else j.segments.last().let { nameAt(it.endLat, it.endLon, it.endPlace) }
    return if (a == null && b == null) null else (a ?: "…") + " → " + (b ?: "…")
}

/** What electricity costs: at home, at a station, and in the battery at a given time. */
class Prices(private val prefs: Prefs, private val book: PlaceBook, stops: List<RefillStop>) {
    private val home = prefs.electricPrice.toDouble()
    private val station = prefs.stationPrice.toDouble().takeIf { it > 0 } ?: home
    val fuel = prefs.fuelPrice.toDouble()
    private val battery = BatteryPrice(
        stops.filter { it.refill.chargedPct != null }
            .map { Charge(it.endMs, it.refill.batteryFromPct ?: 0.0, it.refill.batteryToPct ?: 0.0, charging(it.startMs, it.lat, it.lon)) },
        home,
    )

    /** What was chosen by hand counts. Otherwise the saved home decides; without one everything counts as home. */
    fun atHome(startMs: Long, lat: Double, lon: Double): Boolean =
        prefs.chargedAtHome(startMs) ?: (book[PlaceNames.HOME] == null || book.near(lat, lon, AT_PLACE_M)?.id == PlaceNames.HOME)

    fun charging(startMs: Long, lat: Double, lon: Double): Double = if (atHome(startMs, lat, lon)) home else station

    /** Of a kWh used by a drive that began at [ms]. */
    fun driving(ms: Long): Double = battery.at(ms)

    fun of(j: JourneyItem): Double? = j.segments.mapNotNull { Cost.of(it.toStats(), driving(it.startMs), fuel) }.takeIf { it.isNotEmpty() }?.sum()
}

/** [version] is raised when one of the prices or choices was changed. */
@Composable
fun rememberPrices(repo: Repository, version: Int = 0): Prices {
    val context = LocalContext.current
    val stops by repo.refills.collectAsStateWithLifecycle(initialValue = emptyList())
    val book = rememberBook()
    return remember(stops, book, version) { Prices(Prefs(context), book, stops) }
}

@Composable
fun rememberBook(): PlaceBook {
    val context = LocalContext.current
    remember { PlaceStore.load(context) }
    val book by PlaceStore.book.collectAsStateWithLifecycle()
    return book
}
