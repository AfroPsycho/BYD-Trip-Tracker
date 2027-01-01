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
import android.widget.Toast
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
 * numbers, and a notification that offers to merge the drive with the one before it. A drive that only
 * carries on after a short stop is merged at once, and the window and the notification say so.
 */
class TripAlerts(
    private val context: Context,
    private val repo: Repository,
    private val prefs: Prefs,
    /** Runs work on the recorder's thread. */
    private val run: (suspend () -> Unit) -> Unit,
) {

    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val main = Handler(Looper.getMainLooper())
    private val window = TripEndWindow(context)

    /** The drive the window is about and the one it can be merged with. Used on the recorder's thread only. */
    private class Offer(val earlierId: Long, var laterId: Long, val laterSegments: Set<Long>, val auto: Boolean)

    private var offer: Offer? = null

    init {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_alerts), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    /** [continues]: the segment that this drive carries on with after a short stop. */
    suspend fun tripFinished(journeyId: Long, continues: Long?) {
        val drive = repo.journey(journeyId) ?: return
        val joined = continues?.let { repo.joinTo(it, journeyId) }
        val trip = joined?.let { repo.journey(it) } ?: drive
        val earlier = if (joined == null) repo.mergeCandidateFor(journeyId, prefs) else null
        if (Settings.canDrawOverlays(context)) {
            offer = (joined ?: earlier?.id)?.let { Offer(it, journeyId, drive.segments.map { seg -> seg.id }.toSet(), joined != null) }
            val content = content(trip)
            main.post {
                window.show(
                    content,
                    canMerge = joined != null || earlier != null,
                    autoMerged = joined != null,
                    onOpen = { id -> context.startActivity(openIntent(id)) },
                    onMerge = { run { offer?.let { answerMerge(it.earlierId, it.laterId, true) } } },
                    onSplit = { run { split() } },
                )
            }
        }
        val numbers = values(trip.stats).joinToString("  ·  ") { (label, value) -> "$label: $value" }
        val text = if (joined != null) context.getString(R.string.auto_merged) + "\n" + numbers else numbers
        nm.notify(
            ID_SUMMARY,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(title(trip))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, REQ_OPEN, openIntent(trip.id),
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
                .addAction(0, context.getString(R.string.btn_merge), question(earlier.id, later.id))
                .addAction(0, context.getString(R.string.btn_dismiss), keepApart(earlier.id, later.id))
                .build(),
        )
    }

    /** The person answered the merge suggestion, on the notification or in the window. */
    suspend fun answerMerge(firstId: Long, secondId: Long, merge: Boolean) {
        nm.cancel(ID_MERGE)
        if (firstId < 0 || secondId < 0) return
        if (merge) {
            val done = repo.mergeIds(firstId, secondId)
            // The later trip is now part of the first one, so its own summary leads nowhere.
            if (done) nm.cancel(ID_SUMMARY)
            if (offer?.laterId == secondId) showInWindow(if (done) firstId else secondId, merged = done)
            if (done) main.post { if (!window.isShown) Toast.makeText(context, R.string.merge_done, Toast.LENGTH_LONG).show() }
        } else {
            prefs.dismissMerge(firstId, secondId)
        }
    }

    /** "Split" in the window: takes back the merge that was just made. */
    private suspend fun split() {
        val o = offer ?: return
        val id = repo.splitOff(o.earlierId, o.laterSegments)
        if (id != null) {
            o.laterId = id
            // The person took back what the app did by itself: it must not suggest the same again.
            if (o.auto) prefs.dismissMerge(o.earlierId, id)
        }
        showInWindow(id ?: o.earlierId, merged = id == null)
    }

    /** Shows the numbers and the route of [journeyId], the merged trip or the drive alone. */
    private suspend fun showInWindow(journeyId: Long, merged: Boolean) {
        val trip = repo.journey(journeyId)
        val content = trip?.let { content(it) }
        main.post { if (content != null) window.update(content, merged) else window.hide() }
    }

    private suspend fun content(trip: JourneyItem) = TripEndWindow.Content(
        journeyId = trip.id,
        title = title(trip),
        values = values(trip.stats),
        route = repo.loadTimeline(trip.id).also { it.path },
    )

    fun close() {
        main.post { window.hide() }
    }

    private fun title(j: JourneyItem) =
        context.getString(if (j.isMerged) R.string.trip_end_merged_title else R.string.trip_end_title) + "  " + times(j)

    private fun times(j: JourneyItem) = Fmt.timeOfDay(j.startMs) + " – " + Fmt.timeOfDay(j.endMs)

    private fun values(s: Stats): List<Pair<String, String>> = listOf(
        context.getString(R.string.label_time) to Fmt.duration(s.durationMs),
        context.getString(R.string.label_distance) to Fmt.distance(s.distanceM),
        context.getString(R.string.label_avg_speed) to Fmt.speed(s.avgSpeedKmh),
        context.getString(R.string.label_max_speed) to Fmt.speed(s.maxSpeedKmh),
        context.getString(R.string.label_electric_net) to Fmt.net(s),
        context.getString(R.string.label_fuel) to Fmt.litres(s.fuelMl),
        context.getString(R.string.label_battery) to Fmt.fromTo(s.batteryFromPct, s.batteryToPct),
    )

    private fun openIntent(journeyId: Long) = Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_JOURNEY, journeyId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Asks before merging, over whatever is on screen. */
    private fun question(firstId: Long, secondId: Long): PendingIntent = PendingIntent.getActivity(
        context, REQ_MERGE,
        Intent(context, ConfirmMergeActivity::class.java)
            .putExtra(RecordingService.EXTRA_FIRST, firstId)
            .putExtra(RecordingService.EXTRA_SECOND, secondId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun keepApart(firstId: Long, secondId: Long): PendingIntent =
        PendingIntent.getForegroundService(
            context, REQ_APART,
            Intent(context, RecordingService::class.java)
                .setAction(RecordingService.ACTION_KEEP_APART)
                .putExtra(RecordingService.EXTRA_FIRST, firstId)
                .putExtra(RecordingService.EXTRA_SECOND, secondId),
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
