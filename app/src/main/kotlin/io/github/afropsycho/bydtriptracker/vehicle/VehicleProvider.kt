// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import io.github.afropsycho.bydtriptracker.core.VehicleReading

/**
 * Where energy, fuel and regeneration numbers come from.
 * Version 0.1 only has [GpsOnlyProvider]. A provider that talks to the car comes in phase 2,
 * once the diagnostics report shows what this car's firmware allows.
 */
interface VehicleProvider {
    /** Short name stored with each trip, for example "gps". */
    val name: String

    /** True when [read] can return real car data. */
    val providesVehicleData: Boolean

    /** Latest counters from the car, or null when there are none. Must be quick and must not throw. */
    fun read(): VehicleReading?

    fun close() {}
}

class GpsOnlyProvider : VehicleProvider {
    override val name = "gps"
    override val providesVehicleData = false
    override fun read(): VehicleReading? = null
}
