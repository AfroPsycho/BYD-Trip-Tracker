// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.core.Gear
import io.github.afropsycho.bydtriptracker.core.VehicleDecode
import io.github.afropsycho.bydtriptracker.core.VehicleReading
import java.lang.reflect.Method

/**
 * Reads the car's own numbers through the vehicle classes built into the head unit's firmware.
 * Only no-argument getters are called; nothing is ever written or sent to the car.
 *
 * A thread of its own polls the getters, so a slow or hanging call never blocks recording: when
 * the numbers get old, [read] returns null and the recorder goes on with GPS.
 */
class CarProvider private constructor(context: Context) : VehicleProvider {

    private val permissive = PermissiveContext(context.applicationContext)

    /** One vehicle class of the firmware and the getters used from it. */
    private inner class Device(private val className: String) {
        private var instance: Any? = null
        private var nextTryMs = 0L
        private val methods = HashMap<String, Method?>()

        fun get(getter: String): Double? {
            val target = instance ?: connect() ?: return null
            return try {
                val m = methods.getOrPut(getter) {
                    target.javaClass.methods.firstOrNull { it.name == getter && it.parameterTypes.isEmpty() }
                }
                (m?.invoke(target) as? Number)?.toDouble()
            } catch (_: Throwable) {
                null
            }
        }

        private fun connect(): Any? {
            val now = SystemClock.elapsedRealtime()
            if (now < nextTryMs) return null
            nextTryMs = now + RETRY_MS
            instance = try {
                Class.forName(className).getMethod("getInstance", Context::class.java).invoke(null, permissive)
            } catch (_: Throwable) {
                null
            }
            return instance
        }
    }

    private val speed = Device(SPEED_CLASS)
    private val gearbox = Device("android.hardware.bydauto.gearbox.BYDAutoGearboxDevice")
    private val engine = Device("android.hardware.bydauto.engine.BYDAutoEngineDevice")
    private val statistic = Device("android.hardware.bydauto.statistic.BYDAutoStatisticDevice")

    private val bodywork = Device("android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice")
    private val energy = Device("android.hardware.bydauto.energy.BYDAutoEnergyDevice")

    /** In the order of [VehicleProvider.MEASURED]. */
    private val measuredFrom = listOf(
        speed to "getCurrentSpeed", gearbox to "getGearboxAutoModeType", engine to "getEngineSpeed", engine to "getEnginePower",
        energy to "getEnergyState", energy to "getEnergyMode", energy to "getOperationMode", energy to "getPowerGenerationState",
        energy to "getPowerGenerationValue", speed to "getAccelerateDeepness", speed to "getBrakeDeepness",
        statistic to "getElecPercentageValue", statistic to "getTotalElecConValue", statistic to "getInstantElecConValue",
        statistic to "getTotalFuelConValue", statistic to "getInstantFuelConValue",
        statistic to "getEVMileageValue", statistic to "getHEVMileageValue",
    )

    @Volatile
    override var measuring = false

    @Volatile
    private var measured: DoubleArray? = null

    override fun measured(): DoubleArray? = measured

    private class Snapshot(val reading: VehicleReading, val atMs: Long)

    @Volatile
    private var latest: Snapshot? = null

    @Volatile
    private var running = true

    private val thread = Thread(::poll, "car-data").apply {
        isDaemon = true
        start()
    }

    private fun poll() {
        var slow = VehicleReading()
        var round = 0
        while (running) {
            if (round % SLOW_EVERY == 0) slow = readSlow()
            round++
            val reading = slow.copy(
                speedKmh = VehicleDecode.speedKmh(speed.get("getCurrentSpeed")),
                gear = Gear.fromCode(gearbox.get("getGearboxAutoModeType")),
                powerKw = VehicleDecode.powerKw(engine.get("getEnginePower")),
            )
            if (!measuring) {
                measured = null
            } else if (round % MEASURE_EVERY == 0) {
                measured = DoubleArray(measuredFrom.size) { k -> measuredFrom[k].let { (d, getter) -> d.get(getter) } ?: Double.NaN }
            }
            latest = Snapshot(reading, SystemClock.elapsedRealtime())
            try {
                Thread.sleep(POLL_MS)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun readSlow() = VehicleReading(
        batteryPct = VehicleDecode.percent(statistic.get("getElecPercentageValue")),
        electricWhCounter = VehicleDecode.energyWh(statistic.get("getTotalElecConValue")),
        fuelMlCounter = VehicleDecode.fuelMl(statistic.get("getTotalFuelConValue")),
        evRangeKm = VehicleDecode.rangeKm(statistic.get("getElecDrivingRangeValue")),
        fuelPct = VehicleDecode.percent(statistic.get("getFuelPercentageValue")),
        fuelRangeKm = VehicleDecode.rangeKm(statistic.get("getFuelDrivingRangeValue")),
        evKmCounter = VehicleDecode.odometerKm(statistic.get("getEVMileageValue")),
        hevKmCounter = VehicleDecode.odometerKm(statistic.get("getHEVMileageValue")),
        carOn = VehicleDecode.carOn(bodywork.get("getPowerLevel")),
    )

    override val name: String get() = if (providesVehicleData) "car" else "gps"

    override val providesVehicleData: Boolean get() = read() != null

    override fun read(): VehicleReading? {
        val s = latest ?: return null
        if (SystemClock.elapsedRealtime() - s.atMs > MAX_AGE_MS) return null
        return s.reading.takeUnless { it.isEmpty }
    }

    override fun close() {
        running = false
        thread.interrupt()
    }

    companion object {
        private const val SPEED_CLASS = "android.hardware.bydauto.speed.BYDAutoSpeedDevice"
        private const val POLL_MS = 400L
        private const val SLOW_EVERY = 5
        private const val MEASURE_EVERY = 2
        private const val MAX_AGE_MS = 5_000L
        private const val RETRY_MS = 15_000L

        /** The car's data on a BYD head unit, GPS only on any other device. */
        fun create(context: Context): VehicleProvider = try {
            Class.forName(SPEED_CLASS)
            CarProvider(context)
        } catch (_: Throwable) {
            GpsOnlyProvider()
        }
    }
}
