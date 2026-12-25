// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.nav.Json

/**
 * Remembers who started the recorder: the head unit, or the person by opening the app. Only that
 * tells whether the car lets the app start by itself.
 */
class StartLog(context: Context) {
    private val app = context.applicationContext ?: context
    private val sp = app.getSharedPreferences("starts", Context.MODE_PRIVATE)

    enum class By {
        /** The head unit's start signal. */
        BOOT,

        /** Android brought the recorder back by itself. */
        SYSTEM,

        /** Someone opened the app and the recorder was not running. */
        PERSON,
    }

    data class Entry(
        val atMs: Long,
        val by: By,
        /** Uptime of the head unit at that moment. */
        val upS: Long,
        /** The first start after installing or updating always takes a person. */
        val afterInstall: Boolean,
    )

    val entries: List<Entry>
        get() = try {
            Json.parse(sp.getString("list", null) ?: "[]").list.mapNotNull {
                Entry(
                    it[0].number?.toLong() ?: return@mapNotNull null, By.values().getOrNull(it[1].int ?: -1) ?: return@mapNotNull null,
                    it[2].number?.toLong() ?: 0, it[3].int == 1,
                )
            }
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    @Synchronized
    fun started(by: By) {
        val old = entries
        val updated = try {
            app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            0L
        }
        val first = (old.firstOrNull()?.atMs ?: 0) < updated
        write(listOf(Entry(System.currentTimeMillis(), by, SystemClock.elapsedRealtime() / 1000, first)) + old)
    }

    /** The start signal came. When someone was quicker than the signal, the app would have started by itself. */
    @Synchronized
    fun signal() {
        val old = entries
        val last = old.firstOrNull() ?: return
        if (last.by == By.PERSON && System.currentTimeMillis() - last.atMs in 0..LATE_MS) write(listOf(last.copy(by = By.BOOT)) + old.drop(1))
    }

    /** The recorder had to be started by hand and the person has not been told yet. */
    val needsHelp: Boolean
        get() {
            val last = entries.firstOrNull() ?: return false
            return Prefs(app).autoStart && last.by == By.PERSON && !last.afterInstall && sp.getLong("seen", 0) != last.atMs
        }

    fun seen() = sp.edit().putLong("seen", entries.firstOrNull()?.atMs ?: 0).apply()

    private fun write(list: List<Entry>) {
        val s = list.take(MAX).joinToString(",", "[", "]") { "[${it.atMs},${it.by.ordinal},${it.upS},${if (it.afterInstall) 1 else 0}]" }
        sp.edit().putString("list", s).apply()
    }

    companion object {
        private const val MAX = 20
        private const val LATE_MS = 180_000L

        fun locationAlways(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** BYD's own list of apps that may not start by themselves. */
        fun openBydList(context: Context) {
            val pages = listOfNotNull(
                Intent("android.intent.action.BYD_APPSTARTMANAGEMENT"),
                context.packageManager.getLaunchIntentForPackage("com.byd.appstartmanagement"),
            )
            if (pages.none { open(context, it) }) Toast.makeText(context, R.string.start_no_page, Toast.LENGTH_LONG).show()
        }

        fun openAppSettings(context: Context) {
            val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
            if (!open(context, page)) Toast.makeText(context, R.string.start_no_page, Toast.LENGTH_LONG).show()
        }

        private fun open(context: Context, page: Intent): Boolean = try {
            context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}
