// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.hardware.display.DisplayManager
import android.location.LocationManager
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import io.github.afropsycho.bydtriptracker.BuildConfig
import io.github.afropsycho.bydtriptracker.core.Redact
import java.net.InetSocketAddress
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Finds out what this particular car lets an ordinary app read, and writes a plain text report.
 * Nothing is changed in the car: only classes are looked up and methods whose names start with
 * "get" or "is" and that take no arguments are called. Every call has a time limit.
 *
 * The class names below are CANDIDATES written down from public community notes, not from
 * BYD documentation, and may be wrong for this firmware. A "missing" line is useful information too.
 */
object Probe {

    val CANDIDATE_CLASSES = listOf(
        "android.hardware.bydauto.statistic.BYDAutoStatisticDevice",
        "android.hardware.bydauto.energy.BYDAutoEnergyDevice",
        "android.hardware.bydauto.speed.BYDAutoSpeedDevice",
        "android.hardware.bydauto.engine.BYDAutoEngineDevice",
        "android.hardware.bydauto.instrument.BYDAutoInstrumentDevice",
        "android.hardware.bydauto.charging.BYDAutoChargingDevice",
        "android.hardware.bydauto.gearbox.BYDAutoGearboxDevice",
        "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice",
        "android.hardware.bydauto.tyre.BYDAutoTyreDevice",
        "android.hardware.AVMCamera",
    )

    private const val CALL_TIMEOUT_MS = 1500L
    private const val MAX_CALLS_PER_CLASS = 80
    private const val MAX_METHODS_LISTED = 120

    private val SKIP_WORDS = listOf("callback", "listener", "instance", "register", "service", "binder", "hashcode", "class")

    fun run(context: Context): String {
        val sb = StringBuilder()
        val executor = Executors.newCachedThreadPool()
        try {
            header(context, sb)
            deviceSection(context, sb)
            adbSection(context, sb, executor)
            displaySection(context, sb)
            packagesSection(context, sb)
            servicesSection(sb)
            for (name in CANDIDATE_CLASSES) classSection(context, name, sb, executor)
            sb.append("\n== END ==\n")
        } catch (t: Throwable) {
            sb.append("\nProbe stopped by ").append(t.javaClass.name).append(": ").append(t.message).append('\n')
        } finally {
            executor.shutdownNow()
        }
        return sb.toString()
    }

    private fun header(context: Context, sb: StringBuilder) {
        sb.append("BYD Trip Tracker diagnostics report\n")
        sb.append("App ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.BUILD_DATE).append(")\n")
        sb.append("Created ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())).append("\n")
        sb.append("Package ").append(context.packageName).append("\n\n")
    }

    private fun deviceSection(context: Context, sb: StringBuilder) {
        sb.append("== DEVICE ==\n")
        sb.append("Model: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("Device/product: ").append(Build.DEVICE).append(" / ").append(Build.PRODUCT).append('\n')
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Build display: ").append(Build.DISPLAY).append('\n')
        sb.append("Fingerprint: ").append(Build.FINGERPRINT).append('\n')
        sb.append("Security patch: ").append(if (Build.VERSION.SDK_INT >= 23) Build.VERSION.SECURITY_PATCH else "n/a").append('\n')
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        sb.append("Location providers: ").append(lm?.getProviders(false)?.joinToString() ?: "none").append('\n')
        sb.append('\n')
    }

    private fun adbSection(context: Context, sb: StringBuilder, executor: java.util.concurrent.ExecutorService) {
        sb.append("== ADB (needed for phase 2) ==\n")
        sb.append("adb_enabled setting: ").append(readGlobal(context, "adb_enabled")).append('\n')
        sb.append("adb_wifi_enabled setting: ").append(readGlobal(context, "adb_wifi_enabled")).append('\n')
        sb.append("system property service.adb.tcp.port: ").append(systemProperty("service.adb.tcp.port")).append('\n')
        sb.append("system property persist.adb.tcp.port: ").append(systemProperty("persist.adb.tcp.port")).append('\n')
        for (port in listOf(5555, 5037)) {
            val open = try {
                executor.submit(Callable {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", port), 500)
                        true
                    }
                }).get(1500, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                false
            }
            sb.append("127.0.0.1:").append(port).append(" accepts connections: ").append(open).append('\n')
        }
        sb.append('\n')
    }

    /** Lists the screens an ordinary app can see. Read only. */
    @Suppress("DEPRECATION")
    private fun displaySection(context: Context, sb: StringBuilder) {
        sb.append("== DISPLAYS (needed for the instrument cluster) ==\n")
        try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            for (d in dm.displays) {
                val m = DisplayMetrics()
                d.getRealMetrics(m)
                sb.append("id=").append(d.displayId).append(" name=").append(d.name)
                    .append(" size=").append(m.widthPixels).append('x').append(m.heightPixels)
                    .append(" dpi=").append(m.densityDpi).append(" flags=").append(d.flags).append('\n')
            }
        } catch (t: Throwable) {
            sb.append("could not list: ").append(t.javaClass.simpleName).append('\n')
        }
        sb.append('\n')
    }

    private fun readGlobal(context: Context, key: String): String = try {
        Settings.Global.getString(context.contentResolver, key) ?: "null"
    } catch (t: Throwable) {
        "error ${t.javaClass.simpleName}"
    }

    private fun systemProperty(key: String): String = try {
        val c = Class.forName("android.os.SystemProperties")
        val m = c.getMethod("get", String::class.java, String::class.java)
        (m.invoke(null, key, "") as String).ifEmpty { "(empty)" }
    } catch (t: Throwable) {
        "unreadable (${t.javaClass.simpleName})"
    }

    private fun packagesSection(context: Context, sb: StringBuilder) {
        sb.append("== INSTALLED PACKAGES with byd / dilink / auto in the name ==\n")
        try {
            val pm = context.packageManager
            val list = pm.getInstalledPackages(0)
                .filter { p ->
                    val n = p.packageName.lowercase(Locale.ROOT)
                    n.contains("byd") || n.contains("dilink") || n.contains("autoservice")
                }
                .sortedBy { it.packageName }
            if (list.isEmpty()) sb.append("(none visible)\n")
            for (p in list) sb.append(p.packageName).append("  ").append(p.versionName ?: "?").append('\n')
        } catch (t: Throwable) {
            sb.append("could not list: ").append(t.javaClass.simpleName).append(": ").append(t.message).append('\n')
        }
        sb.append('\n')
    }

    private fun servicesSection(sb: StringBuilder) {
        sb.append("== SYSTEM SERVICES with auto / byd in the name ==\n")
        try {
            val sm = Class.forName("android.os.ServiceManager")
            @Suppress("UNCHECKED_CAST")
            val names = sm.getMethod("listServices").invoke(null) as Array<String>
            val hits = names.filter {
                val n = it.lowercase(Locale.ROOT)
                n.contains("auto") || n.contains("byd")
            }.sorted()
            if (hits.isEmpty()) sb.append("(none in the list of ").append(names.size).append(")\n")
            for (h in hits) sb.append(h).append('\n')
        } catch (t: Throwable) {
            sb.append("not readable by an ordinary app: ").append(t.javaClass.simpleName).append('\n')
        }
        sb.append('\n')
    }

    private fun classSection(context: Context, className: String, sb: StringBuilder, executor: java.util.concurrent.ExecutorService) {
        sb.append("== CLASS ").append(className).append(" ==\n")
        val cls = try {
            Class.forName(className)
        } catch (t: Throwable) {
            sb.append("missing (").append(t.javaClass.simpleName).append(")\n\n")
            return
        }
        sb.append("FOUND\n")

        val methods = try {
            cls.methods.filter { Modifier.isPublic(it.modifiers) }.sortedBy { it.name }
        } catch (t: Throwable) {
            sb.append("methods unreadable: ").append(t.javaClass.simpleName).append("\n\n")
            return
        }
        sb.append("Public methods (").append(methods.size).append("):\n")
        for (m in methods.take(MAX_METHODS_LISTED)) {
            sb.append("  ").append(m.returnType.simpleName).append(' ').append(m.name).append('(')
                .append(m.parameterTypes.joinToString { it.simpleName }).append(")\n")
        }
        if (methods.size > MAX_METHODS_LISTED) sb.append("  ... ").append(methods.size - MAX_METHODS_LISTED).append(" more\n")

        val instance = obtainInstance(context, cls, sb, executor)
        if (instance == null) {
            sb.append("(no instance, getters not called)\n\n")
            return
        }
        sb.append("Getter results:\n")
        var calls = 0
        for (m in methods) {
            if (calls >= MAX_CALLS_PER_CLASS) {
                sb.append("  (call limit reached)\n")
                break
            }
            if (!isSafeGetter(m)) continue
            calls++
            sb.append("  ").append(m.name).append(" = ").append(Redact.value(m.name, callWithTimeout(instance, m, executor))).append('\n')
        }
        sb.append('\n')
    }

    private fun isSafeGetter(m: Method): Boolean {
        if (m.parameterTypes.isNotEmpty() || Modifier.isStatic(m.modifiers)) return false
        val n = m.name
        if (!(n.startsWith("get") || n.startsWith("is"))) return false
        val lower = n.lowercase(Locale.ROOT)
        if (SKIP_WORDS.any { lower.contains(it) }) return false
        val t = m.returnType
        return t.isPrimitive || t == String::class.java || t.isArray && t.componentType.isPrimitive
    }

    private fun obtainInstance(
        context: Context,
        cls: Class<*>,
        sb: StringBuilder,
        executor: java.util.concurrent.ExecutorService,
    ): Any? {
        val getInstance = cls.methods.firstOrNull {
            it.name == "getInstance" && Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.size == 1 && it.parameterTypes[0].isAssignableFrom(Context::class.java)
        }
        if (getInstance == null) {
            sb.append("no static getInstance(Context) found\n")
            return null
        }
        return try {
            val f = executor.submit(Callable { getInstance.invoke(null, context.applicationContext) })
            f.get(CALL_TIMEOUT_MS * 2, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            sb.append("getInstance failed: ").append(describe(t)).append('\n')
            null
        }
    }

    private fun callWithTimeout(target: Any, m: Method, executor: java.util.concurrent.ExecutorService): String {
        val f = executor.submit(Callable { m.invoke(target) })
        return try {
            when (val r = f.get(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                null -> "null"
                is DoubleArray -> r.joinToString(prefix = "[", postfix = "]")
                is IntArray -> r.joinToString(prefix = "[", postfix = "]")
                is FloatArray -> r.joinToString(prefix = "[", postfix = "]")
                is ByteArray -> "byte[${r.size}]"
                else -> r.toString()
            }
        } catch (t: TimeoutException) {
            f.cancel(true)
            "TIMEOUT"
        } catch (t: Throwable) {
            describe(t)
        }
    }

    /** Unwraps reflection exceptions so a permission refusal shows up as SecurityException. */
    private fun describe(t: Throwable): String {
        var e: Throwable = t
        while ((e is java.util.concurrent.ExecutionException || e is java.lang.reflect.InvocationTargetException) && e.cause != null) {
            e = e.cause!!
        }
        return "EXCEPTION " + e.javaClass.simpleName + ": " + (e.message ?: "").take(160)
    }
}
