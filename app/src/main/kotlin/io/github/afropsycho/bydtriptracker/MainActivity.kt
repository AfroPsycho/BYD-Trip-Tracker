// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import io.github.afropsycho.bydtriptracker.ui.AppRoot
import io.github.afropsycho.bydtriptracker.ui.AppTheme

class MainActivity : ComponentActivity() {

    /** A trip to open, set when the person comes here from an end-of-drive notice. */
    private val journeyToOpen = mutableStateOf<Long?>(null)

    /** The map screen was asked for, by a route that starts. */
    private val mapToOpen = mutableStateOf(false)

    private val locationGranted = mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermission()
            if (locationGranted.value) RecordingService.start(this, RecordingService.ACTION_RETRY_LOCATION)
        }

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
        refreshPermission()
        if (savedInstanceState == null) readJourney(intent)
        setContent {
            AppTheme {
                AppRoot(
                    openJourney = journeyToOpen.value,
                    onJourneyOpened = { journeyToOpen.value = null },
                    openMap = mapToOpen.value,
                    onMapOpened = { mapToOpen.value = false },
                    permissionGranted = locationGranted.value,
                    onRequestPermission = ::requestPermissions,
                    onLanguageChanged = { recreate() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readJourney(intent)
    }

    private fun readJourney(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_JOURNEY, -1L) ?: -1L
        if (id > 0) journeyToOpen.value = id
        if (intent?.getBooleanExtra(EXTRA_MAP, false) == true) mapToOpen.value = true
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
        if (locationGranted.value) {
            // Starting again is harmless: it only re-checks that the service is up.
            try {
                RecordingService.start(this)
            } catch (_: Exception) {
            }
        } else if (!Prefs(this).setupSeen) {
            Prefs(this).setupSeen = true
            requestPermissions()
        }
    }

    private fun refreshPermission() {
        locationGranted.value = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissions() {
        // On Android 10 the background permission can be asked together with the others.
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ),
        )
    }

    companion object {
        const val EXTRA_JOURNEY = "journey"
        const val EXTRA_MAP = "map"
    }
}
