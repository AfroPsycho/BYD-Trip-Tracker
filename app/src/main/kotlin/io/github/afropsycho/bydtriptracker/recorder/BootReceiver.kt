// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.afropsycho.bydtriptracker.Prefs

/** Starts the recorder when the head unit boots, so trips are recorded without opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs(context).autoStart) return
        try {
            RecordingService.start(context)
        } catch (_: Exception) {
            // Some head units refuse background starts right after boot; opening the app starts it.
        }
    }
}
