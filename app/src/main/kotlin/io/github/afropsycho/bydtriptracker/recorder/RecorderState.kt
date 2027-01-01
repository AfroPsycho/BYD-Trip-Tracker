// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RecStatus {
    /** The service is not running. */
    STOPPED,

    /** Running, waiting for the car to move. */
    WAITING,

    /** A trip is being recorded. */
    RECORDING,

    /** Location permission is missing. */
    NO_PERMISSION,
}

data class LiveState(
    val status: RecStatus = RecStatus.STOPPED,
    val gpsAccuracyM: Float? = null,
    /** Uptime clock at the last good fix, 0 when there was none. */
    val lastFixUptimeMs: Long = 0,
    val lat: Double? = null,
    val lon: Double? = null,
    val speedKmh: Double = 0.0,
    val altM: Double? = null,
    val headingDeg: Double? = null,
    val distanceM: Double = 0.0,
    val elapsedMs: Long = 0,
    val tripMovingMs: Long = 0,
    val maxSpeedKmh: Double = 0.0,
    /** Letter of the current gear, or null when the car does not tell. */
    val gear: String? = null,
    /** Null when the car does not tell. */
    val carOn: Boolean? = null,
    val batteryPct: Double? = null,
    val fuelPct: Double? = null,
    val rangeKm: Double? = null,
    /** Net: used minus gained. */
    val electricWh: Double? = null,
    val gainedWh: Double? = null,
    val fuelMl: Double? = null,
    val source: String = "gps",
    val vehicleData: Boolean = false,
)

/** What the recorder service shows to the screens. The only state shared between them. */
object RecorderState {
    private val _live = MutableStateFlow(LiveState())
    val live: StateFlow<LiveState> = _live.asStateFlow()

    private val lock = Any()
    private var trailLat = DoubleArray(0)
    private var trailLon = DoubleArray(0)

    fun update(block: (LiveState) -> LiveState) {
        _live.value = block(_live.value)
    }

    fun setTrail(lat: DoubleArray, lon: DoubleArray) = synchronized(lock) {
        trailLat = lat
        trailLon = lon
    }

    /** The points of the trip being recorded, for the live map. */
    fun trail(): Pair<DoubleArray, DoubleArray> = synchronized(lock) { trailLat to trailLon }
}
