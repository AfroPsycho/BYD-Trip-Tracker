// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.app.Application
import android.content.res.Configuration
import io.github.afropsycho.bydtriptracker.maps.RouteKeeper
import io.github.afropsycho.bydtriptracker.ui.FloatingMap
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // The video engine's process needs none of this.
        if (getProcessName() != packageName) return
        registerActivityLifecycleCallbacks(FloatingMap)
        RouteKeeper.purge(this)
        // The map tiles of the engine used before 0.6.1.
        Thread {
            File(filesDir, "osmdroid").deleteRecursively()
            File(cacheDir, "osmdroid").deleteRecursively()
            // The offline packs, up to 0.7.0-dev.37.
            File(filesDir, "offline").deleteRecursively()
            File(noBackupFilesDir, "valhalla.json").delete()
            deleteSharedPreferences("packs")
        }.start()
    }

    /** Android puts the system's own language back then, and numbers and times would follow it. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LocaleHelper.wrap(this)
    }
}
