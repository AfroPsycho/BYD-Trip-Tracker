// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.core

/** Position of the automatic gearbox, in the numbering the car's own gearbox service uses. */
enum class Gear(val code: Int) {
    P(1), R(2), N(3), D(4), M(5), S(6);

    /** A position the car drives forward in. */
    val isForward: Boolean get() = this == D || this == M || this == S

    companion object {
        fun fromCode(code: Double?): Gear? = code?.let { c -> values().firstOrNull { it.code.toDouble() == c } }
    }
}

/**
 * Turns raw numbers of the car's getters into units the app uses, and drops the filler values the
 * firmware returns when it has nothing to say (65535, -1, -10011, about -2147482648 and so on).
 */
object VehicleDecode {
    private fun within(v: Double?, lo: Double, hi: Double): Double? =
        v?.takeIf { !it.isNaN() && it >= lo && it <= hi }

    fun speedKmh(v: Double?): Double? = within(v, 0.0, 250.0)

    fun percent(v: Double?): Double? = within(v, 0.0, 100.0)

    fun rangeKm(v: Double?): Double? = within(v, 0.0, 1999.0)

    /** Negative while the car charges its battery from braking. */
    fun powerKw(v: Double?): Double? = within(v, -400.0, 400.0)

    /** Of the small battery. Some cars tell tenths of a volt or millivolts. */
    fun volts(v: Double?): Double? = within(if (v != null && v > 1000) v / 1000 else if (v != null && v > 60) v / 10 else v, 6.0, 18.0)

    /** The engine's speed. The largest number the car can send means "no data". */
    fun rpm(v: Double?): Double? = within(v, 0.0, 8000.0)

    /** Lifetime kWh to Wh. */
    fun energyWh(kwh: Double?): Double? = counter(kwh)?.let { it * 1000.0 }

    /** Lifetime litres to millilitres. */
    fun fuelMl(litres: Double?): Double? = counter(litres)?.let { it * 1000.0 }

    /** Lifetime kilometres of one kind of driving, whole numbers. */
    fun odometerKm(v: Double?): Double? = counter(v)

    /** The car's power level: 0 off, 1 accessories, 2 on, 3 ready to drive. */
    fun carOn(level: Double?): Boolean? = within(level, 0.0, 3.0)?.let { it >= 2.0 }

    private fun counter(v: Double?): Double? = within(v, 0.0, 999_999.0)?.takeIf { it != 65535.0 }
}

/**
 * Follows one of the car's absolute counters and adds up what it moved since the trip started.
 * A counter that starts over, or jumps by more than a car can use between two reads, is not counted:
 * the total just goes on from the new value.
 *
 * [maxDrop] is how far the counter may go back and still be believed (a net battery counter can sink
 * a little through regeneration, a fuel counter never does).
 */
class CounterTracker(private val maxStep: Double, private val maxDrop: Double) {
    /** Null until the car has given a first value. */
    var total: Double? = null
        private set
    private var last: Double? = null

    fun restore(total: Double?) {
        this.total = total
        last = null
    }

    fun update(counter: Double?): Double? {
        if (counter == null) return total
        val before = last
        val step = if (before == null) 0.0 else counter - before
        val counted = if (step > maxStep || step < -maxDrop) 0.0 else step
        total = (total ?: 0.0) + counted
        last = counter
        return total
    }
}

/**
 * Splits the battery energy of a trip into used and gained.
 *
 * The car only gives a net counter: what braking gives back is already taken off. The gained part
 * is added up from the moments the power is negative; the used part is then net plus gained. When the
 * net counter itself goes down by more than that, its drop is the better number.
 */
class EnergyMeter {
    private val net = CounterTracker(maxStep = 20_000.0, maxDrop = 1_000.0)
    private var fromPower = 0.0
    private var fromDrops = 0.0
    private var lastMs = -1L
    private var started = false

    val netWh: Double? get() = net.total
    val gainedWh: Double? get() = if (started) maxOf(fromPower, fromDrops) else null

    fun restore(netWh: Double?, gainedWh: Double?) {
        net.restore(netWh)
        fromPower = gainedWh ?: 0.0
        fromDrops = gainedWh ?: 0.0
        started = gainedWh != null
        lastMs = -1
    }

    /** [atMs] must come from a clock that never jumps. */
    fun update(atMs: Long, counterWh: Double?, powerKw: Double?) {
        val before = net.total
        val after = net.update(counterWh)
        if (before != null && after != null && after < before) fromDrops += before - after
        if (powerKw != null) {
            val dt = if (lastMs < 0) 0 else (atMs - lastMs).coerceIn(0, MAX_STEP_MS)
            if (powerKw < 0) fromPower += -powerKw * dt / 3600.0
            lastMs = atMs
            started = true
        } else {
            lastMs = -1
        }
    }

    private companion object {
        /** Longer silences are not filled in with the last power. */
        const val MAX_STEP_MS = 3_000L
    }
}

/** Keeps numbers that identify the car out of the diagnostics report. */
object Redact {
    private val VIN_NAME = Regex("VIN|Vin(?![a-z])")
    private val VIN_VALUE = Regex("\\b(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}\\b")
    const val HIDDEN = "(hidden)"

    fun value(getter: String, value: String): String =
        if (VIN_NAME.containsMatchIn(getter)) HIDDEN else VIN_VALUE.replace(value, HIDDEN)
}
