// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.os.SystemClock
import io.github.afropsycho.bydtriptracker.core.CarInfo
import io.github.afropsycho.bydtriptracker.core.CarInfoDecode
import io.github.afropsycho.bydtriptracker.core.VehicleDecode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException

/**
 * The numbers about the car itself, read every few seconds on a thread of their own. Many cars do not
 * give all of them; what is missing stays null and hurts nothing. Getters only, nothing is written.
 */
class CarExtras(context: Context, private val everyMs: Long, private val onRead: (CarInfo) -> Unit) {
    private val permissive = PermissiveContext(context)
    private fun device(name: String) = CarDevice("android.hardware.bydauto.$name", permissive)
    private val ota = device("ota.BYDAutoOtaDevice")
    private val statistic = device("statistic.BYDAutoStatisticDevice")
    private val instrument = device("instrument.BYDAutoInstrumentDevice")
    private val energy = device("energy.BYDAutoEnergyDevice")
    private val tyre = device("tyre.BYDAutoTyreDevice")
    private val charging = device("charging.BYDAutoChargingDevice")
    private val sensor = device("sensor.BYDAutoSensorDevice")
    private val dust = device("pm2p5.BYDAutoPM2p5Device")
    private val radar = device("radar.BYDAutoRadarDevice")

    @Volatile
    private var latest: CarInfo? = null

    @Volatile
    private var latestUp = 0L

    @Volatile
    private var running = true
    private val thread = Thread({
        while (running) {
            val i = read()
            latest = i
            latestUp = SystemClock.elapsedRealtime()
            try {
                onRead(i)
                Thread.sleep(everyMs)
            } catch (_: InterruptedException) {
                return@Thread
            }
        }
    }, "car-extras").apply {
        isDaemon = true
        start()
    }

    fun now(): CarInfo? = latest?.takeIf { SystemClock.elapsedRealtime() - latestUp < everyMs * 3 }

    private fun read(): CarInfo {
        val ev = VehicleDecode.rangeKm(statistic.get("getElecDrivingRangeValue"))
        val fuel = VehicleDecode.rangeKm(statistic.get("getFuelDrivingRangeValue"))
        val evKm = VehicleDecode.odometerKm(statistic.get("getEVMileageValue"))
        val hevKm = VehicleDecode.odometerKm(statistic.get("getHEVMileageValue"))
        val dusts = dust.list("getPM2p5Value")
        return CarInfo(
            volts = VehicleDecode.volts(ota.get("getBatteryPowerVoltage")),
            batteryPct = VehicleDecode.percent(statistic.get("getElecPercentageValue")),
            fuelPct = VehicleDecode.percent(statistic.get("getFuelPercentageValue")),
            rangeKm = if (ev == null && fuel == null) null else (ev ?: 0.0) + (fuel ?: 0.0),
            odometerKm = VehicleDecode.odometerKm(statistic.get("getTotalMileageValue"))?.takeIf { it > 0 }
                ?: if (evKm != null && hevKm != null) evKm + hevKm else null,
            lastDriveKwh100 = CarInfoDecode.rate(statistic.get("getLastElecConPHMValue")),
            last50KmKwh100 = CarInfoDecode.rate(instrument.get("getLast50KmPowerConsume")) ?: CarInfoDecode.rate(energy.get("getLast50KMElectricConAvg")),
            tyres = (1..4).map { CarInfoDecode.tyreKpa(tyre.ofWheel("getTyrePressureValue", it)) },
            tyreAlarm = (1..4).map { tyre.ofWheel("getTyrePressureState", it) == 2.0 || tyre.ofWheel("getTyreAirLeakState", it).let { s -> s == 1.0 || s == 2.0 } },
            chargeKw = CarInfoDecode.chargeKw(charging.get("getChargingPower") ?: charging.get("getChargePower") ?: instrument.get("getExternalChargingPower")),
            chargeLeftMin = CarInfoDecode.minutes(charging.list("getChargingRestTime")),
            locked = CarInfoDecode.locked(ota.get("getLFDoorLockState")),
            slopePct = CarInfoDecode.slopePct(sensor.get("getSlope")),
            outsideC = CarInfoDecode.outsideC(instrument.get("getOutCarTemperature")),
            dustInside = CarInfoDecode.dust(dusts, 0),
            dustOutside = CarInfoDecode.dust(dusts, 1),
            radarCm = CarInfoDecode.radar(radar.list("getAllRadarDistance")),
        )
    }

    /** What the tyre class really answers, for the test button. */
    fun tyreReport(): String = buildString {
        for (g in listOf("getTyrePressureValue", "getTyrePressureState", "getTyreAirLeakState", "getTyreSignalState")) {
            appendLine("$g: " + (1..4).joinToString("  ") { tyre.ofWheel(g, it)?.toString() ?: "–" })
        }
    }

    fun close() {
        running = false
        thread.interrupt()
    }
}

/** The latest numbers for the screens, filled by the recording service. */
object CarInfoState {
    private val _info = MutableStateFlow(CarInfo())
    val info: StateFlow<CarInfo> = _info.asStateFlow()

    fun set(i: CarInfo) {
        _info.value = i
    }
}

/** The voltage of the small battery every five minutes: time in ms, a comma, volts. */
class VoltLog(private val file: File) {
    private var nextUp = 0L

    fun add(volts: Double?) {
        val up = SystemClock.elapsedRealtime()
        if (volts == null || up < nextUp) return
        nextUp = up + EVERY_MS
        try {
            file.parentFile?.mkdirs()
            if (file.length() > MOST) file.writeText(file.readLines().let { it.drop(it.size / 2) }.joinToString("\n", postfix = "\n"))
            file.appendText("${System.currentTimeMillis()},${"%.2f".format(java.util.Locale.ROOT, volts)}\n")
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val EVERY_MS = 300_000L
        private const val MOST = 400_000L

        fun read(files: List<File>, sinceMs: Long): List<Pair<Long, Double>> = files.flatMap { f ->
            try {
                f.readLines().mapNotNull { l ->
                    val t = l.substringBefore(',').toLongOrNull() ?: return@mapNotNull null
                    val v = l.substringAfter(',', "").toDoubleOrNull() ?: return@mapNotNull null
                    if (t >= sinceMs) t to v else null
                }
            } catch (_: IOException) {
                emptyList()
            }
        }.sortedBy { it.first }
    }
}
