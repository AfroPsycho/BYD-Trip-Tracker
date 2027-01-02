// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.hardware.Sensor
import android.hardware.SensorManager

/**
 * The head unit has two acceleration sensors. The one it calls the default repeats the same few numbers
 * for ever, whatever happens to the car; the Bosch one is real. Elsewhere the default is taken.
 */
fun SensorManager.accelerometer(): Sensor? =
    getSensorList(Sensor.TYPE_ACCELEROMETER).firstOrNull { it.name.startsWith("smi230", ignoreCase = true) } ?: getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
