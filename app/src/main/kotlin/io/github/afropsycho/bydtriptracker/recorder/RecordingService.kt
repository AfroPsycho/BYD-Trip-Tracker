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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.MainActivity
import io.github.afropsycho.bydtriptracker.Prefs
import io.github.afropsycho.bydtriptracker.R
import io.github.afropsycho.bydtriptracker.data.AppDatabase
import io.github.afropsycho.bydtriptracker.vehicle.GpsOnlyProvider
import io.github.afropsycho.bydtriptracker.vehicle.VehicleProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

/** Keeps listening to GPS in the background and hands every fix to the [Recorder]. */
class RecordingService : Service(), LocationListener {

    private val executor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private lateinit var recorder: Recorder
    private lateinit var vehicle: VehicleProvider
    private var locationManager: LocationManager? = null
    private var listening = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        vehicle = GpsOnlyProvider()
        recorder = Recorder(AppDatabase.get(this).tripDao(), Prefs(this), vehicle)
        RecorderState.update { it.copy(status = RecStatus.WAITING, source = vehicle.name, vehicleData = vehicle.providesVehicleData) }

        scope.launch {
            recorder.restore(System.currentTimeMillis())
            startListening()
            while (true) {
                delay(30_000)
                recorder.tick(System.currentTimeMillis())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_MANUAL_START -> scope.launch { recorder.manualStart() }
            ACTION_MANUAL_STOP -> scope.launch { recorder.manualStop() }
            ACTION_RELOAD_CONFIG -> scope.launch { recorder.reloadConfig() }
            ACTION_RETRY_LOCATION -> scope.launch { startListening() }
        }
        return START_STICKY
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
            RecorderState.update { it.copy(status = if (recorder.isRecording) RecStatus.RECORDING else RecStatus.WAITING) }
        } catch (e: SecurityException) {
            RecorderState.update { it.copy(status = RecStatus.NO_PERMISSION) }
        } catch (e: IllegalArgumentException) {
            // The device has no GPS provider.
            RecorderState.update { it.copy(status = RecStatus.WAITING) }
        }
    }

    override fun onLocationChanged(location: Location) {
        val fix = GpsFix(
            tMs = if (location.time > 0) location.time else System.currentTimeMillis(),
            lat = location.latitude,
            lon = location.longitude,
            altM = if (location.hasAltitude()) location.altitude else null,
            speedKmh = if (location.hasSpeed()) location.speed * 3.6 else 0.0,
            headingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
        )
        scope.launch { recorder.onGps(fix) }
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
            runBlocking { recorder.shutdown(System.currentTimeMillis()) }
        } catch (_: Exception) {
        }
        vehicle.close()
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
        const val ACTION_RETRY_LOCATION = "io.github.afropsycho.bydtriptracker.RETRY_LOCATION"

        fun start(context: Context, action: String? = null) {
            val i = Intent(context, RecordingService::class.java)
            if (action != null) i.action = action
            ContextCompat.startForegroundService(context, i)
        }
    }
}
