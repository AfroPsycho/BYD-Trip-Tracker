// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.app.NotificationManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.CarInfo
import io.github.afropsycho.bydtriptracker.core.Tyres
import io.github.afropsycho.bydtriptracker.core.VehicleReading
import io.github.afropsycho.bydtriptracker.core.VoltWatch
import io.github.afropsycho.bydtriptracker.core.video.BrakeDetector
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.core.video.ShockDetector
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.vehicle.accelerometer
import io.github.afropsycho.bydtriptracker.vehicle.CarExtras
import io.github.afropsycho.bydtriptracker.vehicle.CarInfoState
import io.github.afropsycho.bydtriptracker.vehicle.VoltLog
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Finds hard braking and knocks while a trip is recorded. [onEvent] comes from the caller's or a sensor thread. */
class EventWatch(context: Context, private val onEvent: (Clip.Reason, Double) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val thread = HandlerThread("knocks").apply { start() }
    private val brake = BrakeDetector()
    private val shock = ShockDetector()
    private var quietUntil = 0L

    /** Whether a trip is being recorded. */
    @Volatile
    var driving = false

    init {
        sm?.accelerometer()?.let { sm.registerListener(this, it, 20_000, Handler(thread.looper)) }
    }

    /** Called about twice a second. */
    fun onCar(car: VehicleReading?) {
        val speed = car?.speedKmh ?: return
        val a = brake.update(SystemClock.elapsedRealtime(), speed, null) ?: return
        if (driving) onEvent(Clip.Reason.BRAKE, a)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val j = shock.jolt(e.values[0], e.values[1], e.values[2])
        val up = SystemClock.elapsedRealtime()
        if (!driving || j < ShockDetector.DRIVING_LIMIT || up < quietUntil) return
        quietUntil = up + 8_000
        onEvent(Clip.Reason.SHOCK, j)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    fun close() {
        sm?.unregisterListener(this)
        thread.quitSafely()
    }
}

/** Follows the numbers about the car itself: history, warnings, and what the bot may tell the person. */
class CarDesk(private val context: Context, private val repo: Repository, private val prefs: Prefs) {
    private val volts = VoltLog(voltFile(context))
    private val voltWatch = VoltWatch()
    private val warned = HashMap<String, Long>()

    /** For the bot, in Turkish like everything the bot says. */
    @Volatile
    private var notes = listOf<String>()

    private val extras = CarExtras(context, 5_000, ::onRead)

    private fun onRead(i: CarInfo) {
        CarInfoState.set(i)
        volts.add(i.volts)
        val out = ArrayList<String>()
        for (w in Tyres.suspicious(i)) {
            val kpa = i.tyres.getOrNull(w)
            warn("tyre$w", ID_TYRE + w, context.getString(R.string.car_tyre_warn, context.resources.getStringArray(R.array.car_wheels)[w]))
            out.add(WHEELS[w] + " lastiği" + (kpa?.let { " ${it.toInt()} kPa" } ?: " hava kaybediyor olabilir"))
        }
        if (voltWatch.low(SystemClock.elapsedRealtime(), i.volts, RecorderState.live.value.carOn)) {
            warn("volts", ID_VOLTS, context.getString(R.string.car_volts_warn, "%.1f".format(i.volts)))
            out.add("12 V aküsü araç çalışırken ${"%.1f".format(java.util.Locale("tr"), i.volts)} V")
        }
        notes = out
    }

    /** At most once a day for the same thing. */
    private fun warn(key: String, id: Int, text: String) {
        val now = System.currentTimeMillis()
        if (now - (warned[key] ?: 0) < 86_400_000L) return
        warned[key] = now
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(
            id,
            NotificationCompat.Builder(context, TripAlerts.CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(context.getString(R.string.nav_car)).setContentText(text).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build(),
        )
    }

    private var told = 0L

    /** What the bot may show on request, as the inside of a JSON object. No position. */
    suspend fun report(): String {
        val i = CarInfoState.info.value
        val o = JSONObject()
        val car = JSONObject()
        fun JSONObject.opt2(k: String, v: Number?) {
            if (v != null) put(k, v)
        }
        car.opt2("volts", i.volts)
        car.opt2("battery", i.batteryPct)
        car.opt2("fuel", i.fuelPct)
        car.opt2("range", i.rangeKm)
        car.opt2("odometer", i.odometerKm)
        car.opt2("chargeKw", i.chargeKw)
        car.opt2("chargeLeftMin", i.chargeLeftMin)
        car.put("notes", JSONArray(notes))
        o.put("car", car)
        EngineControl.files(context)?.let { o.put("sentry", it.readConfig().sentry) }
        val last = repo.journeys.first().firstOrNull { !it.isOpen }
        if (last != null && last.endMs != told) {
            val s = last.stats
            val t = JSONObject().put("start", last.startMs).put("end", last.endMs).put("ms", s.durationMs).put("km", s.distanceM / 1000).put("avg", s.avgSpeedKmh).put("max", s.maxSpeedKmh)
            t.opt2("kwh", s.electricWh?.div(1000))
            t.opt2("fuel", s.fuelMl?.div(1000))
            t.opt2("from", s.batteryFromPct)
            t.opt2("to", s.batteryToPct)
            o.put("trip", t)
            val charges = JSONArray()
            for (r in repo.refills.first().filter { it.refill.chargedPct != null }.take(5)) {
                charges.put(
                    JSONObject().put("at", r.startMs).put("from", r.refill.batteryFromPct).put("to", r.refill.batteryToPct)
                        .put("kwh", (r.refill.chargedWh(prefs.tank) ?: 0.0) / 1000),
                )
            }
            o.put("charges", charges)
            sent = last.endMs
        }
        return o.toString().removeSurrounding("{", "}")
    }

    private var sent = 0L

    /** The bot has got the last report. */
    fun reported() {
        told = sent
    }

    fun close() = extras.close()

    companion object {
        private const val ID_TYRE = 20
        private const val ID_VOLTS = 24
        private val WHEELS = listOf("Sol ön", "Sağ ön", "Sol arka", "Sağ arka")

        fun voltFile(c: Context) = File(c.filesDir, "volts.csv")
    }
}
