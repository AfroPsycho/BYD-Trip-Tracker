// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import io.github.afropsycho.bydtriptracker.MainActivity
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Stats
import io.github.afropsycho.bydtriptracker.data.JourneyItem
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.ui.Fmt

/**
 * What the head unit shows when a drive ends, whatever app is on screen: a window with the numbers
 * of the drive (when the person allowed drawing over other apps), a notification with the same
 * numbers, and a notification that offers to merge the drive with the one before it.
 */
class TripAlerts(private val context: Context, private val repo: Repository, private val prefs: Prefs) {

    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val main = Handler(Looper.getMainLooper())
    private val window = TripEndWindow(context)

    init {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_alerts), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    suspend fun tripFinished(journeyId: Long) {
        val trip = repo.journey(journeyId) ?: return
        val earlier = repo.mergeCandidateFor(journeyId, prefs)
        if (Settings.canDrawOverlays(context)) {
            main.post {
                window.show(
                    title = context.getString(R.string.trip_end_title),
                    subtitle = times(trip),
                    values = values(trip.stats),
                    onOpen = { context.startActivity(openIntent(journeyId)) },
                    onMerge = earlier?.let { e -> { RecordingService.start(context, mergeIntent(e.id, journeyId, true)) } },
                )
            }
        }
        val text = values(trip.stats).joinToString("  ·  ") { (label, value) -> "$label: $value" }
        nm.notify(
            ID_SUMMARY,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(context.getString(R.string.trip_end_title) + "  " + times(trip))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, REQ_OPEN, openIntent(journeyId),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .build(),
        )
        if (earlier != null) suggestMerge(earlier, trip) else nm.cancel(ID_MERGE)
    }

    private fun suggestMerge(earlier: JourneyItem, later: JourneyItem) {
        val text = context.getString(
            R.string.merge_suggestion_body,
            Fmt.timeOfDay(earlier.startMs), Fmt.timeOfDay(earlier.endMs),
            Fmt.timeOfDay(later.startMs), Fmt.timeOfDay(later.endMs),
            Fmt.minutes(later.startMs - earlier.endMs),
        )
        nm.notify(
            ID_MERGE,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(context.getString(R.string.merge_suggestion_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.btn_merge), answer(REQ_MERGE, earlier.id, later.id, true))
                .addAction(0, context.getString(R.string.btn_dismiss), answer(REQ_APART, earlier.id, later.id, false))
                .build(),
        )
    }

    /** The person answered the merge suggestion, on the notification or in the window. */
    suspend fun answerMerge(firstId: Long, secondId: Long, merge: Boolean) {
        nm.cancel(ID_MERGE)
        if (firstId < 0 || secondId < 0) return
        if (merge) {
            repo.mergeIds(firstId, secondId)
            // The later trip is now part of the first one, so its own summary leads nowhere.
            nm.cancel(ID_SUMMARY)
        } else {
            prefs.dismissMerge(firstId, secondId)
        }
    }

    fun close() {
        main.post { window.hide() }
    }

    private fun times(j: JourneyItem) = Fmt.timeOfDay(j.startMs) + " – " + Fmt.timeOfDay(j.endMs)

    private fun values(s: Stats): List<Pair<String, String>> = listOf(
        context.getString(R.string.label_time) to Fmt.duration(s.durationMs),
        context.getString(R.string.label_distance) to Fmt.distance(s.distanceM),
        context.getString(R.string.label_avg_speed) to Fmt.speed(s.avgSpeedKmh),
        context.getString(R.string.label_max_speed) to Fmt.speed(s.maxSpeedKmh),
        context.getString(R.string.label_electric) to Fmt.kwh(s.electricWh),
        context.getString(R.string.label_fuel) to Fmt.litres(s.fuelMl),
    )

    private fun openIntent(journeyId: Long) = Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_JOURNEY, journeyId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun mergeIntent(firstId: Long, secondId: Long, merge: Boolean) =
        Intent(context, RecordingService::class.java)
            .setAction(if (merge) RecordingService.ACTION_MERGE else RecordingService.ACTION_KEEP_APART)
            .putExtra(RecordingService.EXTRA_FIRST, firstId)
            .putExtra(RecordingService.EXTRA_SECOND, secondId)

    private fun answer(request: Int, firstId: Long, secondId: Long, merge: Boolean): PendingIntent =
        PendingIntent.getForegroundService(
            context, request, mergeIntent(firstId, secondId, merge),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val CHANNEL = "alerts"
        const val ID_SUMMARY = 2
        const val ID_MERGE = 3
        const val REQ_OPEN = 10
        const val REQ_MERGE = 11
        const val REQ_APART = 12
    }
}
