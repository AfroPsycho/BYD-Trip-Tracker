// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.video

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.LocaleHelper
import io.github.afropsycho.bydtriptracker.R
import java.io.File
import kotlin.system.exitProcess

/**
 * The engine inside the app, for when ADB is not allowed: it records drives, but ends with the car.
 * It has a process of its own, so that trouble with the cameras cannot take the trip recorder along.
 */
class VideoService : Service() {
    private var engine: Engine? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(2, notification())
        if (engine == null) {
            val root = EngineControl.root(this)
            if (root == null) {
                stopSelf()
            } else {
                val address = intent?.getStringExtra(ADDRESS).orEmpty()
                val token = intent?.getStringExtra(TOKEN).orEmpty()
                val link = if (address.isEmpty() || token.isEmpty()) null else EngineLink(address, token)
                engine = Engine(VideoFiles(root), Engine.APP, this, this, link) {
                    Handler(Looper.getMainLooper()).post {
                        engine = null
                        stopSelf()
                    }
                }.also { it.start() }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("video", getString(R.string.video_title), NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(this, "video").setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.app_name)).setContentText(getString(R.string.video_running)).setOngoing(true).build()
    }

    companion object {
        const val ADDRESS = "address"
        const val TOKEN = "token"
    }
}

/**
 * The engine started over ADB with the rights of the device's shell. Started by the script that
 * [EngineControl] writes, with the shared folder as the only argument and the bot's key in the environment.
 */
object SentryMain {
    @SuppressLint("PrivateApi")
    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args.firstOrNull() ?: return)
        // The system's part can hang right after a start. The script tries again.
        val hang = Thread {
            try {
                Thread.sleep(15_000)
                System.err.println("no system context")
                Runtime.getRuntime().halt(3)
            } catch (_: InterruptedException) {
            }
        }
        hang.isDaemon = true
        hang.start()
        try {
            Looper.prepareMainLooper()
            val c = Class.forName("android.app.ActivityThread")
            val system = c.getMethod("getSystemContext").invoke(c.getMethod("systemMain").invoke(null)) as Context
            val shell = try {
                system.createPackageContext("com.android.shell", 0)
            } catch (_: Exception) {
                system
            }
            val own = system.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
            hang.interrupt()
            val address = System.getenv("BTT_BOT").orEmpty()
            val token = System.getenv("BTT_BOT_TOKEN").orEmpty()
            val link = if (address.isEmpty() || token.isEmpty()) null else EngineLink(address, token)
            Engine(VideoFiles(root), Engine.ADB, own, shell, link) { exitProcess(0) }.start()
        } catch (e: Throwable) {
            e.printStackTrace()
            Runtime.getRuntime().halt(4)
        }
        Looper.loop()
    }
}
