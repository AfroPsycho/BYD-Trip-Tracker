// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.app.Application
import org.osmdroid.config.Configuration
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val cfg = Configuration.getInstance()
        // The OpenStreetMap tile policy asks for a User-Agent that identifies the app.
        cfg.userAgentValue = "BYDTripTracker/${BuildConfig.VERSION_NAME} (+${BuildConfig.REPO_URL})"
        // Keep everything in app-private folders, so no storage permission is needed.
        cfg.osmdroidBasePath = File(filesDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidTileCache = File(cacheDir, "osmdroid/tiles").apply { mkdirs() }
        cfg.tileFileSystemCacheMaxBytes = 300L * 1024 * 1024
        cfg.tileFileSystemCacheTrimBytes = 240L * 1024 * 1024
    }
}
