// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import java.time.Instant
import java.util.Locale

object Gpx {
    /** One track, one track segment per recorded segment, so breaks are not drawn as lines. */
    fun write(name: String, segments: List<List<Fix>>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"BYD Trip Tracker\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <trk>\n    <name>").append(escape(name)).append("</name>\n")
        for (seg in segments) {
            if (seg.isEmpty()) continue
            sb.append("    <trkseg>\n")
            for (f in seg.sortedBy { it.tMs }) {
                sb.append("      <trkpt lat=\"").append(fmt(f.lat, 7)).append("\" lon=\"").append(fmt(f.lon, 7)).append("\">")
                if (f.altM != null) sb.append("<ele>").append(fmt(f.altM, 1)).append("</ele>")
                sb.append("<time>").append(Instant.ofEpochMilli(f.tMs)).append("</time>")
                sb.append("</trkpt>\n")
            }
            sb.append("    </trkseg>\n")
        }
        sb.append("  </trk>\n</gpx>\n")
        return sb.toString()
    }

    fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun fmt(v: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", v)
}

object Csv {
    const val HEADER =
        "time,lat,lon,alt_m,speed_kmh,heading_deg,dist_m,battery_pct,electric_wh,fuel_ml,regen_wh,power_kw,segment"

    fun write(t: Timeline): String {
        val sb = StringBuilder(HEADER).append('\n')
        for (i in 0 until t.size) {
            sb.append(Instant.ofEpochMilli(t.tMs[i])).append(',')
                .append(num(t.lat[i], 7)).append(',')
                .append(num(t.lon[i], 7)).append(',')
                .append(num(t.alt[i], 1)).append(',')
                .append(num(t.speedKmh[i], 1)).append(',')
                .append(num(t.headingDeg[i], 0)).append(',')
                .append(num(t.distM[i], 1)).append(',')
                .append(num(t.batteryPct[i], 1)).append(',')
                .append(num(t.electricWh[i], 1)).append(',')
                .append(num(t.fuelMl[i], 1)).append(',')
                .append(num(t.regenWh[i], 1)).append(',')
                .append(num(t.powerKw[i], 1)).append(',')
                .append(t.segmentOf[i])
                .append('\n')
        }
        return sb.toString()
    }

    private fun num(v: Double, digits: Int): String =
        if (v.isNaN()) "" else String.format(Locale.ROOT, "%.${digits}f", v)
}
