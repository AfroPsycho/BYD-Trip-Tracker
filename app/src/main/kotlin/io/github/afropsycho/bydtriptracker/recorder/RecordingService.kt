// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.recorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.MainActivity
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.core.video.Clip
import io.github.afropsycho.bydtriptracker.data.AppDatabase
import io.github.afropsycho.bydtriptracker.data.Repository
import io.github.afropsycho.bydtriptracker.data.TripFill
import io.github.afropsycho.bydtriptracker.nav.BotLink
import io.github.afropsycho.bydtriptracker.nav.Cluster
import io.github.afropsycho.bydtriptracker.nav.IncomingRoutes
import io.github.afropsycho.bydtriptracker.nav.MusicVolume
import io.github.afropsycho.bydtriptracker.nav.Navigator
import io.github.afropsycho.bydtriptracker.ui.FloatingMap
import io.github.afropsycho.bydtriptracker.vehicle.CarProvider
import io.github.afropsycho.bydtriptracker.vehicle.VehicleProvider
import io.github.afropsycho.bydtriptracker.maps.PlaceWriter
import io.github.afropsycho.bydtriptracker.maps.RouteKeeper
import io.github.afropsycho.bydtriptracker.video.EngineControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Keeps listening to GPS in the background and hands every fix to the [Recorder]. */
class RecordingService : Service(), LocationListener {

    private val executor = Executors.newSingleThreadExecutor()
    private val engineThread = Executors.newSingleThreadScheduledExecutor()
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private lateinit var recorder: Recorder
    private lateinit var vehicle: VehicleProvider
    private lateinit var alerts: TripAlerts
    private lateinit var desk: CarDesk
    private lateinit var events: EventWatch
    private var locationManager: LocationManager? = null
    private var listening = false
    private var lastGpsUptime = 0L
    private var startKnown = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        vehicle = CarProvider.create(this)
        alerts = TripAlerts(this, Repository(this), Prefs(this)) { work -> scope.launch { work() } }
        recorder = Recorder(AppDatabase.get(this).tripDao(), Prefs(this), vehicle, EngineControl.boot(this)) { journeyId, continues ->
            scope.launch { alerts.tripFinished(journeyId, continues) }
            scope.launch { TripFill.run(this@RecordingService) }
        }
        RecorderState.update { it.copy(status = RecStatus.WAITING, source = vehicle.name, vehicleData = vehicle.providesVehicleData) }

        MusicVolume.recover(this)
        desk = CarDesk(this, Repository(this), Prefs(this))
        events = EventWatch(this) { reason, strength -> flag(reason, strength) }
        BotLink.start(this, desk::report, desk::reported)
        engineThread.scheduleWithFixedDelay({
            try {
                EngineControl.tick(this)
            } catch (_: Exception) {
                // The next round tries again. Recording the trip does not depend on it.
            }
        }, 3, 4, TimeUnit.SECONDS)
        IncomingRoutes.offerInterrupted(this)

        scope.launch {
            recorder.restore(System.currentTimeMillis())
            startListening()
            launch { TripFill.run(this@RecordingService) }
            var nextPurge = 0L
            var nextTick = SystemClock.elapsedRealtime() + TICK_MS
            val measure = MeasureLog(this@RecordingService)
            var nextMeasure = 0L
            while (true) {
                delay(VEHICLE_MS)
                recorder.onVehicle()
                events.driving = recorder.isRecording
                events.onCar(vehicle.read())
                if (SystemClock.elapsedRealtime() >= nextPurge) {
                    nextPurge = SystemClock.elapsedRealtime() + PURGE_MS
                    launch(Dispatchers.IO) { RouteKeeper.purge(this@RecordingService) }
                }
                launch(Dispatchers.IO) { PlaceWriter.tick(this@RecordingService, RecorderState.live.value) }
                launch(Dispatchers.Main) {
                    val live = RecorderState.live.value
                    Navigator.tick(if (live.vehicleData) live.speedKmh else null, live.gear)
                    Cluster.tick(this@RecordingService)
                    FloatingMap.tick(this@RecordingService)
                    BotLink.onGear(live.gear)
                }
                val now = SystemClock.elapsedRealtime()
                if (now >= nextMeasure) {
                    nextMeasure = now + MEASURE_MS
                    vehicle.measuring = recorder.isRecording
                    measure.tick(recorder.isRecording, vehicle.measured())
                }
                if (now >= nextTick) {
                    nextTick = now + TICK_MS
                    recorder.tick()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!startKnown) {
            startKnown = true
            val by = intent?.getStringExtra(EXTRA_BY)
            StartLog(this).started(
                if (intent == null) StartLog.By.SYSTEM else StartLog.By.values().firstOrNull { it.name == by } ?: StartLog.By.PERSON,
            )
        }
        when (intent?.action) {
            ACTION_MANUAL_START -> scope.launch { recorder.manualStart() }
            ACTION_MANUAL_STOP -> scope.launch { recorder.manualStop() }
            ACTION_RELOAD_CONFIG -> scope.launch { recorder.reloadConfig() }
            ACTION_FLAG -> flag(Clip.Reason.BUTTON, null)
            ACTION_RETRY_LOCATION -> scope.launch { startListening() }
            ACTION_MERGE, ACTION_KEEP_APART -> {
                val first = intent.getLongExtra(EXTRA_FIRST, -1)
                val second = intent.getLongExtra(EXTRA_SECOND, -1)
                val merge = intent.action == ACTION_MERGE
                scope.launch { alerts.answerMerge(first, second, merge) }
            }
        }
        return START_STICKY
    }

    /** Marks this moment on the trip and asks the video engine, if it runs, to keep what is around it. */
    private fun flag(reason: Clip.Reason, strength: Double?) {
        EngineControl.files(this)?.takeIf { it.readConfig().wanted }?.wantFlag(reason)
        scope.launch { recorder.mark(reason.name, strength) }
    }

    private fun startListening() {
        if (listening) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            RecorderState.update { it.copy(status = RecStatus.NO_PERMISSION) }
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        try {
            // Callbacks arrive on the main thread and are handed to the recorder's own thread.
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
            listening = true
            listenToNetwork(lm)
            RecorderState.update { it.copy(status = if (recorder.isRecording) RecStatus.RECORDING else RecStatus.WAITING) }
        } catch (e: SecurityException) {
            RecorderState.update { it.copy(status = RecStatus.NO_PERMISSION) }
        } catch (e: IllegalArgumentException) {
            // The device has no GPS provider.
            RecorderState.update { it.copy(status = RecStatus.WAITING) }
        }
    }

    /** Positions from Wi-Fi and mobile data, where the head unit has them. They fill in while GPS has none. */
    private fun listenToNetwork(lm: LocationManager) {
        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, this, Looper.getMainLooper())
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
            // No network provider on this device.
        }
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsUptime = now
        } else if (lastGpsUptime > 0 && now - lastGpsUptime < GPS_LOST_MS) {
            return
        }
        Navigator.onLocation(location)
        val fix = GpsFix(
            tMs = if (location.time > 0) location.time else System.currentTimeMillis(),
            lat = location.latitude,
            lon = location.longitude,
            altM = if (location.hasAltitude()) location.altitude else null,
            speedKmh = 0.0,
            headingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
        )
        val speed = when {
            location.hasSpeed() -> location.speed * 3.6
            location.provider == LocationManager.GPS_PROVIDER -> 0.0
            else -> null
        }
        scope.launch { recorder.onGps(fix, speed) }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    override fun onDestroy() {
        try {
            locationManager?.removeUpdates(this)
        } catch (_: SecurityException) {
        }
        listening = false
        // Save what is in memory; the trip stays open and carries on if the service comes back soon.
        try {
            runBlocking { recorder.shutdown() }
        } catch (_: Exception) {
        }
        vehicle.close()
        desk.close()
        events.close()
        engineThread.shutdownNow()
        BotLink.stop()
        alerts.close()
        scope.cancel()
        executor.shutdown()
        RecorderState.update { it.copy(status = RecStatus.STOPPED) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        const val ACTION_MANUAL_START = "io.github.afropsycho.bydtriptracker.MANUAL_START"
        const val ACTION_MANUAL_STOP = "io.github.afropsycho.bydtriptracker.MANUAL_STOP"
        const val ACTION_RELOAD_CONFIG = "io.github.afropsycho.bydtriptracker.RELOAD_CONFIG"
        const val ACTION_FLAG = "io.github.afropsycho.bydtriptracker.FLAG"
        const val ACTION_MERGE = "io.github.afropsycho.bydtriptracker.MERGE"
        const val ACTION_KEEP_APART = "io.github.afropsycho.bydtriptracker.KEEP_APART"
        const val EXTRA_FIRST = "first"
        const val EXTRA_SECOND = "second"
        const val EXTRA_BY = "by"
        private const val VEHICLE_MS = 500L
        private const val MEASURE_MS = 950L
        private const val PURGE_MS = 3_600_000L
        private const val TICK_MS = 30_000L
        private const val GPS_LOST_MS = 10_000L
        const val ACTION_RETRY_LOCATION = "io.github.afropsycho.bydtriptracker.RETRY_LOCATION"

        fun start(context: Context, action: String? = null) =
            start(context, Intent(context, RecordingService::class.java).setAction(action))

        fun start(context: Context, intent: Intent) {
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
