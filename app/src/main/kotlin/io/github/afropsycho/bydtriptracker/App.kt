// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker

import android.app.Application
import io.github.afropsycho.bydtriptracker.offline.PackStore
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        PackStore.start(this)
        // The map tiles of the engine used before 0.6.1.
        Thread {
            File(filesDir, "osmdroid").deleteRecursively()
            File(cacheDir, "osmdroid").deleteRecursively()
        }.start()
    }
}
