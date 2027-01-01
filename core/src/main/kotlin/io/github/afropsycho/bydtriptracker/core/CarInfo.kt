// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

import kotlin.math.atan

/** What the car says about itself besides driving. Everything is null when the car does not say it. */
data class CarInfo(
    val volts: Double? = null,
    val batteryPct: Double? = null,
    val fuelPct: Double? = null,
    val rangeKm: Double? = null,
    val odometerKm: Double? = null,
    /** kWh per 100 km, by the car's own reckoning. */
    val lastDriveKwh100: Double? = null,
    val last50KmKwh100: Double? = null,
    /** kPa: front left, front right, rear left, rear right. */
    val tyres: List<Double?> = emptyList(),
    /** The car itself says that a wheel loses air or has too little. */
    val tyreAlarm: List<Boolean> = emptyList(),
    /** Power from the charger in kW; 0 while not charging. */
    val chargeKw: Double? = null,
    val chargeLeftMin: Int? = null,
    val locked: Boolean? = null,
    val slopePct: Double? = null,
    val outsideC: Double? = null,
    /** Fine dust in µg/m³. */
    val dustInside: Int? = null,
    val dustOutside: Int? = null,
    /** Parking sensors in cm, in the car's own order. */
    val radarCm: List<Int> = emptyList(),
) {
    val slopeDegrees: Double? get() = slopePct?.let { Math.toDegrees(atan(it / 100)) }
}

/** From the raw numbers of the car to believable ones. Most of these were never seen on a real car yet, so the limits are strict. */
object CarInfoDecode {
    private fun within(v: Double?, lo: Double, hi: Double) = v?.takeIf { it in lo..hi }

    /** To kPa, whatever the unit is set to. */
    fun tyreKpa(v: Double?): Double? = when {
        v == null -> null
        v in 1.0..5.0 -> v * 100
        v in 15.0..70.0 -> v * 6.895
        else -> within(v, 100.0, 500.0)
    }

    /** A rate per 100 km. The largest number the car can send, 102.3, means "no data". */
    fun rate(v: Double?): Double? = v?.takeIf { it > 0 && it < 100 }

    fun chargeKw(v: Double?): Double? = within(v, 0.0, 300.0)

    fun minutes(hoursAndMinutes: DoubleArray?): Int? {
        val a = hoursAndMinutes ?: return null
        if (a.size < 2 || a[0] !in 0.0..98.0 || a[1] !in 0.0..59.0 || a[0] + a[1] <= 0) return null
        return (a[0] * 60 + a[1]).toInt()
    }

    /** 1 open, 2 locked. Anything else is no answer. */
    fun locked(v: Double?): Boolean? = when (v) {
        1.0 -> false
        2.0 -> true
        else -> null
    }

    fun slopePct(v: Double?): Double? = within(v, -60.0, 60.0)

    fun outsideC(v: Double?): Double? = within(v, -40.0, 60.0)

    fun dust(a: DoubleArray?, i: Int): Int? = within(a?.getOrNull(i), 0.0, 999.0)?.toInt()

    /** 150 and more: nothing near. */
    fun radar(a: DoubleArray?): List<Int> = a?.map { it.toInt() }?.takeIf { l -> l.all { it in 0..255 } && l.any { it in 1..149 } } ?: emptyList()
}

/** Looks for a wheel that loses air. */
object Tyres {
    private const val LEAST_KPA = 190.0

    /** So much below the other wheel of the same axle. Both are equally warm, so heat does not explain it. */
    private const val APART_KPA = 30.0

    /** The numbers (0..3) of the wheels to look at. */
    fun suspicious(info: CarInfo): List<Int> = (0..3).filter { i ->
        val own = info.tyres.getOrNull(i)
        val other = info.tyres.getOrNull(i xor 1)
        info.tyreAlarm.getOrNull(i) == true || own != null && (own < LEAST_KPA || other != null && other - own >= APART_KPA)
    }
}

/** Tells once when the small battery stays low although the car is on and should be charging it. */
class VoltWatch {
    private var since = -1L

    fun low(upMs: Long, volts: Double?, carOn: Boolean?): Boolean {
        if (volts == null || carOn != true || volts >= LIMIT) {
            since = -1
            return false
        }
        if (since < 0) since = upMs
        return upMs - since >= 60_000
    }

    private companion object {
        const val LIMIT = 12.5
    }
}
