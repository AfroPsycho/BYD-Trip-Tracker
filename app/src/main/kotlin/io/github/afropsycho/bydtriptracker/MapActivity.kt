// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.nav.PlaceStore
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import io.github.afropsycho.bydtriptracker.ui.AppTheme
import io.github.afropsycho.bydtriptracker.ui.MapAsk
import io.github.afropsycho.bydtriptracker.ui.MapOnlyScreen

/** Only the map, as an app of its own beside the main one: for half of a split screen, and for the shortcuts. */
class MapActivity : ComponentActivity() {
    private val ask = mutableStateOf<MapAsk?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    /** Android puts the system's own language back then, and numbers and times would follow it. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LocaleHelper.wrap(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) read(intent)
        setContent { AppTheme { MapOnlyScreen(ask.value, { ask.value = null }) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    override fun onResume() {
        super.onResume()
        try {
            RecordingService.start(this)
        } catch (_: Exception) {
            // Without it the map has no position, but it can still be searched.
        }
    }

    private fun read(i: Intent?) {
        // Opened again from the list of recent apps: the shortcut was for back then.
        if (i == null || i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (i.getBooleanExtra(EXTRA_SEARCH, false)) ask.value = MapAsk(search = true, place = null)
        val id = i.getStringExtra(EXTRA_PLACE) ?: return
        PlaceStore.load(this)
        val place = PlaceStore.book.value[id]?.toPlace() ?: return
        // Guidance that runs is not thrown away by a tap: the place can be made a stop of it.
        if (Navigator.state.value.destination == null) Navigator.start(this, listOf(place)) else ask.value = MapAsk(search = false, place = place)
    }

    companion object {
        const val EXTRA_SEARCH = "search"
        const val EXTRA_PLACE = "place"
    }
}
