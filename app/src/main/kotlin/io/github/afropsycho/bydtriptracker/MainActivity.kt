// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.Manifest
import android.content.Context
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

    private val locationGranted = mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermission()
            if (locationGranted.value) RecordingService.start(this, RecordingService.ACTION_RETRY_LOCATION)
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermission()
        setContent {
            AppTheme {
                AppRoot(
                    permissionGranted = locationGranted.value,
                    onRequestPermission = ::requestPermissions,
                    onLanguageChanged = { recreate() },
                )
            }
        }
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
}
