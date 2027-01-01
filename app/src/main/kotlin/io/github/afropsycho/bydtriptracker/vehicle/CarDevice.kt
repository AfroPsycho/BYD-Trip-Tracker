// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.core.Gear
import io.github.afropsycho.bydtriptracker.core.VehicleDecode
import java.lang.reflect.Method

/**
 * One vehicle class of the firmware and the getters used from it. Only methods that read: their names
 * begin with "get", and the only argument ever given is the number of a wheel. Nothing is ever written.
 */
internal class CarDevice(private val className: String, private val context: PermissiveContext) {
    private var instance: Any? = null
    private var nextTryMs = 0L
    private val methods = HashMap<String, Method?>()

    fun get(getter: String): Double? = (raw(getter) as? Number)?.toDouble()

    /** [wheel] 1..4: front left, front right, rear left, rear right. */
    fun ofWheel(getter: String, wheel: Int): Double? {
        val target = instance ?: connect() ?: return null
        return try {
            val m = methods.getOrPut("$getter/1") {
                target.javaClass.methods.firstOrNull { it.name == getter && it.name.startsWith("get") && it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType)) }
            }
            (m?.invoke(target, wheel) as? Number)?.toDouble()
        } catch (_: Throwable) {
            null
        }
    }

    fun list(getter: String): DoubleArray? = when (val v = raw(getter)) {
        is DoubleArray -> v
        is IntArray -> DoubleArray(v.size) { v[it].toDouble() }
        is FloatArray -> DoubleArray(v.size) { v[it].toDouble() }
        else -> null
    }

    private fun raw(getter: String): Any? {
        val target = instance ?: connect() ?: return null
        return try {
            methods.getOrPut(getter) { target.javaClass.methods.firstOrNull { it.name == getter && it.parameterTypes.isEmpty() } }?.invoke(target)
        } catch (_: Throwable) {
            null
        }
    }

    private fun connect(): Any? {
        val now = SystemClock.elapsedRealtime()
        if (now < nextTryMs) return null
        nextTryMs = now + RETRY_MS
        instance = try {
            Class.forName(className).getMethod("getInstance", Context::class.java).invoke(null, context)
        } catch (_: Throwable) {
            null
        }
        return instance
    }

    private companion object {
        const val RETRY_MS = 15_000L
    }
}

/**
 * The few numbers the video engine needs, read once a second on a thread of their own, so that a
 * getter that hangs stops nothing else.
 */
class CarWatch(context: Context) {
    class Now(
        val atUp: Long,
        /** Null when the car does not say. */
        val on: Boolean?,
        /** Nothing at all is switched on. */
        val off: Boolean,
        val gear: Gear?,
        val speedKmh: Double?,
        val volts: Double?,
        val batteryPct: Double?,
    )

    private val permissive = PermissiveContext(context)
    private val speed = CarDevice(CarProvider.SPEED_CLASS, permissive)
    private val gearbox = CarDevice("android.hardware.bydauto.gearbox.BYDAutoGearboxDevice", permissive)
    private val bodywork = CarDevice("android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice", permissive)
    private val ota = CarDevice("android.hardware.bydauto.ota.BYDAutoOtaDevice", permissive)
    private val statistic = CarDevice("android.hardware.bydauto.statistic.BYDAutoStatisticDevice", permissive)

    @Volatile
    private var latest: Now? = null

    @Volatile
    private var running = true
    private val thread = Thread(::poll, "car-watch").apply {
        isDaemon = true
        start()
    }

    /** Null when the numbers are older than ten seconds. */
    fun now(): Now? = latest?.takeIf { SystemClock.elapsedRealtime() - it.atUp < 10_000 }

    private fun poll() {
        var volts: Double? = null
        var battery: Double? = null
        var round = 0
        while (running) {
            if (round++ % 5 == 0) {
                volts = VehicleDecode.volts(ota.get("getBatteryPowerVoltage"))
                battery = VehicleDecode.percent(statistic.get("getElecPercentageValue"))
            }
            val level = bodywork.get("getPowerLevel")
            latest = Now(
                SystemClock.elapsedRealtime(), VehicleDecode.carOn(level), level == 0.0, Gear.fromCode(gearbox.get("getGearboxAutoModeType")),
                VehicleDecode.speedKmh(speed.get("getCurrentSpeed")), volts, battery,
            )
            try {
                Thread.sleep(1_000)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    fun close() {
        running = false
        thread.interrupt()
    }
}
