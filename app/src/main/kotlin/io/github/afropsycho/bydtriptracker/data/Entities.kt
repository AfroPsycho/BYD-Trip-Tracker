// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.afropsycho.bydtriptracker.core.Fix
import io.github.afropsycho.bydtriptracker.core.Stats

/** What the person sees in the list. One or more recorded segments belong to it. */
@Entity(tableName = "journeys")
data class JourneyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String? = null,
    val createdMs: Long,
)

/** One recorded drive (ignition on to ignition off). Merging only changes [journeyId]. */
@Entity(
    tableName = "segments",
    indices = [Index("journeyId")],
    foreignKeys = [
        ForeignKey(
            entity = JourneyEntity::class,
            parentColumns = ["id"],
            childColumns = ["journeyId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val journeyId: Long,
    val startMs: Long,
    val endMs: Long,
    /** True while the drive is still being recorded (or the app stopped before it was closed). */
    val open: Boolean,
    val distanceM: Double,
    val durationMs: Long,
    val movingMs: Long,
    val maxSpeedKmh: Double,
    val ascentM: Double,
    val descentM: Double,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val electricWh: Double?,
    val fuelMl: Double?,
    val regenWh: Double?,
    val maxPowerKw: Double?,
    val batteryFromPct: Double?,
    val batteryToPct: Double?,
    val rangeFromKm: Double?,
    val rangeToKm: Double?,
    val fuelFromPct: Double?,
    val fuelToPct: Double?,
    /** "gps" or the name of the vehicle data source. */
    val source: String,
    /** Kilometres the car counted as electric and as hybrid; it counts whole ones. */
    val evKm: Double? = null,
    val hevKm: Double? = null,
    /** The streets it began and ended in. Null until looked up, empty when there is none with a name. */
    val startPlace: String? = null,
    val endPlace: String? = null,
    /** Hard braking and hard acceleration; null until counted. */
    val brakes: Int? = null,
    val launches: Int? = null,
    /** Whether sentry was switched on when the car was parked after this drive. */
    val sentry: Boolean? = null,
) {
    fun toStats() = Stats(
        distanceM = distanceM,
        durationMs = durationMs,
        movingMs = movingMs,
        maxSpeedKmh = maxSpeedKmh,
        ascentM = ascentM,
        descentM = descentM,
        electricWh = electricWh,
        fuelMl = fuelMl,
        regenWh = regenWh,
        maxPowerKw = maxPowerKw,
        batteryFromPct = batteryFromPct,
        batteryToPct = batteryToPct,
        rangeFromKm = rangeFromKm,
        rangeToKm = rangeToKm,
        fuelFromPct = fuelFromPct,
        fuelToPct = fuelToPct,
        evKm = evKm,
        hevKm = hevKm,
    )
}

@Entity(
    tableName = "samples",
    indices = [Index("segmentId")],
    foreignKeys = [
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val segmentId: Long,
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    val altM: Double?,
    val speedKmh: Double,
    val headingDeg: Double?,
    val accuracyM: Double?,
    val distM: Double,
    val batteryPct: Double?,
    val electricWh: Double?,
    val fuelMl: Double?,
    val regenWh: Double?,
    val powerKw: Double?,
    val evRangeKm: Double?,
    val fuelRangeKm: Double?,
    val fuelPct: Double?,
    /** See [Fix.upMs]. */
    val upMs: Long? = null,
    val boot: Int? = null,
) {
    fun toFix() = Fix(
        tMs = tMs, lat = lat, lon = lon, altM = altM, speedKmh = speedKmh, headingDeg = headingDeg,
        accuracyM = accuracyM, distM = distM, batteryPct = batteryPct, electricWh = electricWh,
        fuelMl = fuelMl, regenWh = regenWh, powerKw = powerKw, evRangeKm = evRangeKm, fuelRangeKm = fuelRangeKm,
        fuelPct = fuelPct, upMs = upMs, boot = boot,
    )

    companion object {
        fun from(segmentId: Long, f: Fix) = SampleEntity(
            segmentId = segmentId, tMs = f.tMs, lat = f.lat, lon = f.lon, altM = f.altM,
            speedKmh = f.speedKmh, headingDeg = f.headingDeg, accuracyM = f.accuracyM, distM = f.distM,
            batteryPct = f.batteryPct, electricWh = f.electricWh, fuelMl = f.fuelMl,
            regenWh = f.regenWh, powerKw = f.powerKw, evRangeKm = f.evRangeKm, fuelRangeKm = f.fuelRangeKm,
            fuelPct = f.fuelPct, upMs = f.upMs, boot = f.boot,
        )
    }
}

/** Something that happened on a drive: hard braking, a knock, or the button. */
@Entity(
    tableName = "marks",
    indices = [Index("segmentId")],
    foreignKeys = [
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val segmentId: Long,
    val tMs: Long,
    /** A name of Clip.Reason. */
    val kind: String,
    /** In m/s². */
    val strength: Double?,
)
