// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.afropsycho.bydtriptracker.Prefs

/** Starts the recorder when the head unit starts or the app was updated, so trips are recorded without opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs(context).autoStart) return
        StartLog(context).signal()
        try {
            RecordingService.start(
                context,
                Intent(context, RecordingService::class.java).putExtra(RecordingService.EXTRA_BY, StartLog.By.BOOT.name),
            )
        } catch (_: Exception) {
            // Refused: the recorder then starts when the app is opened, and the app says that it had to.
        }
    }
}
