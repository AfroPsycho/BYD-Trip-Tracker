// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.nav

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.MapActivity
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.PlaceBook
import io.github.afropsycho.bydtriptracker.core.nav.PlaceNames
import io.github.afropsycho.bydtriptracker.core.nav.SavedPlace
import io.github.afropsycho.bydtriptracker.recorder.RecordingService
import io.github.afropsycho.bydtriptracker.ui.FloatingMap
import io.github.afropsycho.bydtriptracker.ui.askForOverlay

/** Ways to the map from outside the app. */
object MapShortcuts {
    /** Home first, then work, then the rest. */
    fun ordered(book: PlaceBook): List<SavedPlace> =
        listOfNotNull(book[PlaceNames.HOME], book[PlaceNames.WORK]) + book.places.filter { it.id != PlaceNames.HOME && it.id != PlaceNames.WORK }

    fun search(c: Context): Intent = open(c).putExtra(MapActivity.EXTRA_SEARCH, true).setData(Uri.parse("btt:search"))

    fun place(c: Context, id: String): Intent = open(c).putExtra(MapActivity.EXTRA_PLACE, id).setData(Uri.fromParts("btt", "place", id))

    fun open(c: Context): Intent = Intent(c, MapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** For the home screen: search, and the saved places, one tap from guidance. */
class MapWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = views(context)
        for (id in ids) manager.updateAppWidget(id, views)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FLOAT) return super.onReceive(context, intent)
        if (FloatingMap.open(context)) {
            // It brings the positions.
            try {
                RecordingService.start(context)
            } catch (_: RuntimeException) {
            }
        } else {
            askForOverlay(context)
        }
    }

    companion object {
        private const val ACTION_FLOAT = "io.github.afropsycho.bydtriptracker.FLOATING_MAP"
        private val SLOTS = intArrayOf(R.id.place1, R.id.place2, R.id.place3, R.id.place4, R.id.place5, R.id.place6)

        /** The saved places have changed. */
        fun refresh(c: Context) {
            val manager = AppWidgetManager.getInstance(c) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(c, MapWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(c))
        }

        private fun views(c: Context): RemoteViews {
            val words = LocaleHelper.wrap(c)
            PlaceStore.load(c)
            val places = MapShortcuts.ordered(PlaceStore.book.value).take(SLOTS.size)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return RemoteViews(c.packageName, R.layout.map_widget).apply {
                setTextViewText(R.id.search, words.getString(R.string.nav_search))
                setOnClickPendingIntent(R.id.search, PendingIntent.getActivity(c, 0, MapShortcuts.search(c), flags))
                setTextViewText(R.id.floating, words.getString(R.string.map_float))
                setOnClickPendingIntent(R.id.floating, PendingIntent.getBroadcast(c, 0, Intent(c, MapWidget::class.java).setAction(ACTION_FLOAT), flags))
                setTextViewText(R.id.empty, words.getString(R.string.widget_empty))
                setViewVisibility(R.id.empty, if (places.isEmpty()) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.row1, if (places.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.row2, if (places.size > 3) View.VISIBLE else View.GONE)
                SLOTS.forEachIndexed { i, slot ->
                    val p = places.getOrNull(i)
                    setViewVisibility(slot, if (p == null) View.INVISIBLE else View.VISIBLE)
                    if (p != null) {
                        setTextViewText(slot, p.name)
                        setOnClickPendingIntent(slot, PendingIntent.getActivity(c, 0, MapShortcuts.place(c, p.id), flags))
                    }
                }
            }
        }
    }
}
