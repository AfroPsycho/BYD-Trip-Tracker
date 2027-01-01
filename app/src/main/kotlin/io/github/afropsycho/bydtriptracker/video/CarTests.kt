// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.vehicle.CarExtras
import java.io.File
import java.io.IOException

/** Tests that the person starts on the diagnostics screen. They read and look, nothing more. */
object CarTests {
    /** Fetches one picture on the very way the dashcam uses, and tells what happened. */
    fun camera(context: Context): String = buildString {
        appendLine("BYD Trip Tracker ${BuildConfig.VERSION_NAME}, camera test")
        val f = EngineControl.files(context)
        if (f == null) {
            appendLine("no shared storage")
            return@buildString
        }
        appendLine("ADB: ${EngineControl.adb.value}")
        appendLine("camera class in the app: ${AvmCamera.exists}")
        val from = System.currentTimeMillis()
        val end = SystemClock.elapsedRealtime() + 60_000
        var errors = ""
        while (SystemClock.elapsedRealtime() < end) {
            f.wantLook()
            val s = f.readStatus()
            if (s != null && s.error.isNotEmpty() && s.error != errors) {
                errors = s.error
                appendLine("after ${(System.currentTimeMillis() - from) / 1000} s: ${s.error}")
            }
            if (f.live.lastModified() > from) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.live.path, o)
                appendLine("PICTURE after ${(System.currentTimeMillis() - from) / 1000} s: ${o.outWidth}×${o.outHeight}, ${f.live.length() / 1024} KB")
                appendLine("camera ${s?.size}, ${s?.fps?.toInt()} fps, engine: ${s?.host}")
                try {
                    val to = File(context.getExternalFilesDir("diagnostics"), "camera.jpg")
                    f.live.copyTo(to, overwrite = true)
                    appendLine("saved: ${to.path}")
                } catch (_: IOException) {
                }
                return@buildString
            }
            Thread.sleep(500)
        }
        appendLine("NO PICTURE within 60 s")
        appendLine("trouble: ${EngineControl.trouble.value}")
        try {
            appendLine("engine.log:")
            f.log.readLines().takeLast(30).forEach { appendLine(it) }
        } catch (_: IOException) {
            appendLine("no log: the engine did not start")
        }
    }

    fun tyres(context: Context): String {
        val x = CarExtras(context.applicationContext, 60_000) { }
        return try {
            // The first reading also connects to the car.
            Thread.sleep(1_500)
            val i = x.now()
            "BYD Trip Tracker ${BuildConfig.VERSION_NAME}, tyres and other numbers\n1 front left, 2 front right, 3 rear left, 4 rear right\n\n" + x.tyreReport() +
                "\n" + (i?.toString()?.replace(", ", "\n") ?: "nothing was read")
        } finally {
            x.close()
        }
    }
}
