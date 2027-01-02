// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.afropsycho.bydtriptracker.MainActivity
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.Geo
import io.github.afropsycho.bydtriptracker.core.nav.Place
import io.github.afropsycho.bydtriptracker.core.nav.TargetEvent
import io.github.afropsycho.bydtriptracker.recorder.AskWindow
import io.github.afropsycho.bydtriptracker.ui.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A route that waits for a yes. */
data class IncomingRoute(
    /** The bot's name for it; null when it is guidance that was cut off. */
    val target: String?,
    val stops: List<Place>,
    /** Stops that were already reached. */
    val done: Int = 0,
    /** Who sent it, when it was not the owner of the bot. */
    val from: String = "",
)

/**
 * Asks before guidance starts that nobody asked for on this screen: a destination from Telegram, or
 * the rest of a route after the head unit was off. Unanswered, it waits on the map screen. There is
 * only one at a time; a new one takes its place. Main thread only.
 */
object IncomingRoutes {
    private val _waiting = MutableStateFlow<IncomingRoute?>(null)
    val waiting: StateFlow<IncomingRoute?> = _waiting.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: AskWindow? = null
    private var preview: Job? = null

    /** [context] must speak the app's language, as the recording service does. */
    fun offer(context: Context, route: IncomingRoute) {
        close(context)
        _waiting.value = route
        val telegram = route.target != null
        val running = Navigator.state.value.destination
        val title = context.getString(if (telegram) R.string.incoming_title else R.string.resume_title)
        val lines = ArrayList<String>()
        if (route.from.isNotEmpty()) lines.add(context.getString(R.string.incoming_from, route.from))
        if (route.stops.size == 1) {
            lines.add(route.stops[0].name)
        } else {
            route.stops.take(MAX_LINES).forEachIndexed { i, p -> lines.add("${i + 1 + route.done}. ${p.name}") }
            if (route.stops.size > MAX_LINES) lines.add(context.getString(R.string.incoming_more, route.stops.size - MAX_LINES))
        }
        if (running != null) lines.add(context.getString(R.string.incoming_replaces, running.name))
        val w = AskWindow(context)
        window = w
        val shown = w.show(title, lines, R.string.incoming_start, R.string.btn_no) { answer ->
            preview?.cancel()
            when (answer) {
                AskWindow.Answer.YES -> accept(context)
                AskWindow.Answer.NO -> refuse(context)
                AskWindow.Answer.NONE -> report(route, TargetEvent.Type.CLOSED)
            }
        }
        if (!shown) notify(context, title, lines)
        preview = scope.launch {
            val from = Navigator.position() ?: return@launch
            val r = MapServices(context).route(from, route.stops).value ?: return@launch
            w.setDetail(Fmt.distance(r.lengthM) + "  ·  " + Fmt.minutes((r.durationS * 1000).toLong()))
        }
    }

    fun accept(context: Context) {
        val r = _waiting.value ?: return
        close(context)
        _waiting.value = null
        Navigator.start(context, r.stops, r.done)
        report(r, TargetEvent.Type.STARTED)
        try {
            context.startActivity(mapIntent(context))
        } catch (_: Exception) {
            // Not allowed to come to the front: the guidance speaks all the same.
        }
    }

    fun refuse(context: Context) {
        val r = _waiting.value ?: return
        close(context)
        _waiting.value = null
        if (r.target == null) Navigator.forgetInterrupted(context)
        report(r, TargetEvent.Type.CANCELLED)
    }

    /** After a start of the head unit: the stops that were still ahead when it went off. */
    fun offerInterrupted(context: Context) {
        val (stops, done) = Navigator.interrupted(context) ?: return
        scope.launch {
            delay(SETTLE_MS)
            // Something else was started or came in meanwhile.
            if (Navigator.state.value.destination != null || _waiting.value != null) return@launch
            val at = Navigator.position()
            val last = stops.last()
            // The car stands at the destination already.
            if (stops.size == 1 && at != null && Geo.distanceM(at.lat, at.lon, last.lat, last.lon) < THERE_M) {
                Navigator.forgetInterrupted(context)
                return@launch
            }
            offer(context, IncomingRoute(null, stops, done))
        }
    }

    private fun report(r: IncomingRoute, type: TargetEvent.Type) {
        r.target?.let { BotLink.report(TargetEvent(it, type)) }
    }

    private fun close(context: Context) {
        preview?.cancel()
        window?.hide()
        window = null
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID)
    }

    private fun mapIntent(context: Context) = Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_MAP, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Without the permission for windows, a notification leads to the map screen, where the route waits. */
    private fun notify(context: Context, title: String, lines: List<String>) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.notif_channel_incoming), NotificationManager.IMPORTANCE_HIGH))
        val text = lines.joinToString("\n")
        nm.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_directions)
                .setContentTitle(title)
                .setContentText(lines.first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, ID, mapIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
    }

    private const val CHANNEL = "incoming"
    private const val ID = 4
    private const val MAX_LINES = 5
    private const val THERE_M = 300.0
    private const val SETTLE_MS = 8_000L
}
