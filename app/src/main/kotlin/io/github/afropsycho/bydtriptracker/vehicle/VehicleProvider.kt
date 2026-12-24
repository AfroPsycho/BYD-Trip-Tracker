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

    fun close() {}
}

class GpsOnlyProvider : VehicleProvider {
    override val name = "gps"
    override val providesVehicleData = false
    override fun read(): VehicleReading? = null
}
