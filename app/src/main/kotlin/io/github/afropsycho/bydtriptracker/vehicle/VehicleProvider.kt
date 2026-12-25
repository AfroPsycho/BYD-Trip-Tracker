// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import io.github.afropsycho.bydtriptracker.core.VehicleReading

/** Where speed, gear, energy, fuel and range come from: [CarProvider], or GPS only on other devices. */
interface VehicleProvider {
    /** Short name stored with each trip, for example "gps". */
    val name: String

    /** True while [read] returns real car data. */
    val providesVehicleData: Boolean

    /** Latest numbers from the car, or null when there are none. Must be quick and must not throw. */
    fun read(): VehicleReading?

    /**
     * Raw numbers of the engine and the battery for [MEASURED], once a second while [measuring]. Null
     * when the car has none. Only for finding out what these numbers mean while driving.
     */
    fun measured(): DoubleArray? = null

    var measuring: Boolean
        get() = false
        set(_) {}

    fun close() {}

    companion object {
        /** Names of the values of [measured], in order. No position and nothing that identifies the car. */
        val MEASURED = listOf(
            "speed_kmh", "gear", "engine_rpm", "power_kw", "energy_state", "energy_mode", "operation_mode", "generation_state",
            "generation_value", "accelerator", "brake", "battery_pct", "electric_kwh", "electric_now", "fuel_l", "fuel_now", "ev_km", "hev_km",
        )
    }
}

class GpsOnlyProvider : VehicleProvider {
    override val name = "gps"
    override val providesVehicleData = false
    override fun read(): VehicleReading? = null
}
