// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.vehicle.VehicleProvider
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes the car's engine and battery numbers of a drive to a file, once a second, to find out how
 * much of the gained electricity comes from the engine. It holds no position and stays on the device
 * until the person sends it. Used from one thread only.
 */
class MeasureLog(private val context: Context) {
    private var out: BufferedWriter? = null
    private var startMs = 0L
    private var lines = 0

    /** Call once a second. [values] is null when the car says nothing. */
    fun tick(recording: Boolean, values: DoubleArray?) {
        if (!recording) {
            close()
            return
        }
        if (values == null) return
        try {
            val w = out ?: open()
            w.write(((SystemClock.elapsedRealtime() - startMs) / 1000).toString())
            for (v in values) {
                w.write(",")
                if (!v.isNaN()) w.write(if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else v.toString())
            }
            w.write("\n")
            // The head unit can lose power at any moment.
            if (++lines % 10 == 0) w.flush()
        } catch (_: IOException) {
            close()
        }
    }

    private fun open(): BufferedWriter {
        val dir = folder(context)
        dir.mkdirs()
        files(context).drop(KEEP - 1).forEach { it.delete() }
        val w = File(dir, "olcum-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".csv").bufferedWriter()
        startMs = SystemClock.elapsedRealtime()
        lines = 0
        w.write("second," + VehicleProvider.MEASURED.joinToString(",") + "\n")
        out = w
        return w
    }

    fun close() {
        try {
            out?.close()
        } catch (_: IOException) {
        }
        out = null
    }

    companion object {
        private const val KEEP = 20

        private fun folder(context: Context) = context.getExternalFilesDir("measure") ?: File(context.filesDir, "measure")

        /** Newest first. */
        fun files(context: Context): List<File> =
            folder(context).listFiles { f -> f.name.endsWith(".csv") }?.sortedByDescending { it.name } ?: emptyList()
    }
}
