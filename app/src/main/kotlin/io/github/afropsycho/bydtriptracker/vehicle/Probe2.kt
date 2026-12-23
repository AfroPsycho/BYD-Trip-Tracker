// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
package io.github.afropsycho.bydtriptracker.vehicle

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import io.github.afropsycho.bydtriptracker.BuildConfig
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Phase-2, read-only probe. It tries to read the vehicle data that [Probe] found locked behind
 * BYDAUTO_* permissions, by a client-side trick seen in community projects: the BYD framework
 * checks those permissions on the CLIENT side, against the Context handed to getInstance(). A
 * Context that reports the BYDAUTO_* permissions as granted makes the getters work without a
 * platform signature. This is read only: it calls no-argument getters and NEVER sends a command
 * to the car (no set*, no postEvent, no ADB shell command).
 *
 * What it checks:
 *  1. For each vehicle class: the same getters [Probe] called, but with the permissive context,
 *     so we see which values come back and which still throw.
 *  2. The 12 V battery voltage via BYDAutoOtaDevice.getBatteryPowerVoltage().
 *  3. Whether /system/framework/bmmcamera.jar and the camera classes exist (does not open a camera).
 *  4. The instrument-cluster virtual display (fission_bg_xdjaVirtualSurface): present or not.
 *
 * If the permissive context returns real numbers, the app can read vehicle data with no ADB at all.
 * If it still throws SecurityException, phase 2 needs the ADB helper process instead.
 */
object Probe2 {

    /** Classes with no-argument getters worth reading. OTA is read on its own for the 12 V value. */
    private val DATA_CLASSES = listOf(
        "android.hardware.bydauto.statistic.BYDAutoStatisticDevice",
        "android.hardware.bydauto.energy.BYDAutoEnergyDevice",
        "android.hardware.bydauto.speed.BYDAutoSpeedDevice",
        "android.hardware.bydauto.engine.BYDAutoEngineDevice",
        "android.hardware.bydauto.charging.BYDAutoChargingDevice",
        "android.hardware.bydauto.gearbox.BYDAutoGearboxDevice",
        "android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice",
        "android.hardware.bydauto.tyre.BYDAutoTyreDevice",
        "android.hardware.bydauto.instrument.BYDAutoInstrumentDevice",
    )

    private val CAMERA_CLASSES = listOf(
        "android.hardware.AVMCamera",
        "android.hardware.IBYDCameraService",
        "android.hardware.IBYDCameraUser",
        "com.byd.bydcamera.AVMCamera",
    )

    private const val OTA_CLASS = "android.hardware.bydauto.ota.BYDAutoOtaDevice"
    private const val CLUSTER_SURFACE = "fission_bg_xdjaVirtualSurface"

    private const val CALL_TIMEOUT_MS = 1500L
    private const val INSTANCE_TIMEOUT_MS = 3000L
    private const val MAX_CALLS_PER_CLASS = 90

    private val SKIP_WORDS = listOf(
        "callback", "listener", "instance", "register", "service", "binder", "hashcode", "class",
        "permission", "getpermission", "setpermission",
    )

    /** A Context that answers GRANTED for every android.permission.BYDAUTO_* check. Read only. */
    private class PermissiveContext(base: Context) : ContextWrapper(base) {
        private fun ours(p: String?) = p != null && p.startsWith("android.permission.BYDAUTO_")
        override fun enforceCallingOrSelfPermission(permission: String, message: String?) {
            if (!ours(permission)) super.enforceCallingOrSelfPermission(permission, message)
        }
        override fun enforceCallingPermission(permission: String, message: String?) {
            if (!ours(permission)) super.enforceCallingPermission(permission, message)
        }
        override fun enforcePermission(permission: String, pid: Int, uid: Int, message: String?) {
            if (!ours(permission)) super.enforcePermission(permission, pid, uid, message)
        }
        override fun checkCallingOrSelfPermission(permission: String): Int =
            if (ours(permission)) PackageManager.PERMISSION_GRANTED
            else super.checkCallingOrSelfPermission(permission)
        override fun checkCallingPermission(permission: String): Int =
            if (ours(permission)) PackageManager.PERMISSION_GRANTED
            else super.checkCallingPermission(permission)
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (ours(permission)) PackageManager.PERMISSION_GRANTED
            else super.checkPermission(permission, pid, uid)
    }

    fun run(context: Context): String {
        val sb = StringBuilder()
        val executor = Executors.newCachedThreadPool()
        try {
            header(context, sb)
            val permissive = PermissiveContext(context.applicationContext)
            for (name in DATA_CLASSES) classSection(context, permissive, name, sb, executor)
            otaSection(context, permissive, sb, executor)
            cameraSection(sb)
            clusterSection(context, sb)
            sb.append("\n== END ==\n")
        } catch (t: Throwable) {
            sb.append("\nProbe2 stopped by ").append(t.javaClass.name).append(": ").append(t.message).append('\n')
        } finally {
            executor.shutdownNow()
        }
        return sb.toString()
    }

    private fun header(context: Context, sb: StringBuilder) {
        sb.append("BYD Trip Tracker phase-2 (read-only) diagnostics\n")
        sb.append("App ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.BUILD_DATE).append(")\n")
        sb.append("Created ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())).append("\n")
        sb.append("Package ").append(context.packageName).append("\n")
        sb.append("This probe only reads. It calls no-argument getters through a permissive context and\n")
        sb.append("sends no command to the car.\n\n")
    }

    private fun classSection(
        context: Context,
        permissive: Context,
        className: String,
        sb: StringBuilder,
        executor: ExecutorService,
    ) {
        sb.append("== ").append(className).append(" (permissive context) ==\n")
        val cls = try {
            Class.forName(className)
        } catch (t: Throwable) {
            sb.append("missing (").append(t.javaClass.simpleName).append(")\n\n")
            return
        }
        // Prefer an instance built with the permissive context; fall back to the real one and swap
        // its mContext field to the permissive context.
        var instance = obtainInstance(cls, permissive, sb, executor)
        if (instance == null) {
            instance = obtainInstance(cls, context.applicationContext, sb, executor)
            if (instance != null) {
                val swapped = swapContext(instance, permissive)
                sb.append("context swap on real instance: ").append(swapped).append('\n')
            }
        }
        if (instance == null) {
            sb.append("(no instance)\n\n")
            return
        }
        sb.append("Getter results:\n")
        var calls = 0
        var ok = 0
        var denied = 0
        for (m in cls.methods.filter { Modifier.isPublic(it.modifiers) }.sortedBy { it.name }) {
            if (calls >= MAX_CALLS_PER_CLASS) {
                sb.append("  (call limit reached)\n")
                break
            }
            if (!isSafeGetter(m)) continue
            calls++
            val r = callWithTimeout(instance, m, executor)
            if (r.startsWith("EXCEPTION SecurityException")) denied++ else ok++
            sb.append("  ").append(m.name).append(" = ").append(r).append('\n')
        }
        sb.append("summary: ").append(ok).append(" readable, ").append(denied).append(" permission-denied\n\n")
    }

    private fun otaSection(context: Context, permissive: Context, sb: StringBuilder, executor: ExecutorService) {
        sb.append("== ").append(OTA_CLASS).append(" — 12 V battery voltage ==\n")
        val cls = try {
            Class.forName(OTA_CLASS)
        } catch (t: Throwable) {
            sb.append("missing (").append(t.javaClass.simpleName).append(")\n\n")
            return
        }
        var instance = obtainInstance(cls, permissive, sb, executor)
        if (instance == null) {
            instance = obtainInstance(cls, context.applicationContext, sb, executor)
            if (instance != null) swapContext(instance, permissive)
        }
        if (instance == null) {
            sb.append("(no instance)\n\n")
            return
        }
        for (getter in listOf("getBatteryPowerVoltage", "getBatteryPower", "getBatteryVoltage")) {
            val m = cls.methods.firstOrNull {
                it.name == getter && it.parameterTypes.isEmpty() && !Modifier.isStatic(it.modifiers)
            }
            if (m == null) {
                sb.append("  ").append(getter).append(" = (not present)\n")
            } else {
                sb.append("  ").append(getter).append(" = ").append(callWithTimeout(instance, m, executor)).append('\n')
            }
        }
        sb.append('\n')
    }

    private fun cameraSection(sb: StringBuilder) {
        sb.append("== CAMERA ==\n")
        for (path in listOf("/system/framework/bmmcamera.jar", "/system/framework/AVMCamera.jar")) {
            sb.append(path).append(" exists: ").append(fileExists(path)).append('\n')
        }
        for (name in CAMERA_CLASSES) {
            val found = try {
                Class.forName(name); "FOUND"
            } catch (t: Throwable) {
                "missing (" + t.javaClass.simpleName + ")"
            }
            sb.append("class ").append(name).append(": ").append(found).append('\n')
        }
        sb.append("(camera not opened)\n\n")
    }

    private fun clusterSection(context: Context, sb: StringBuilder) {
        sb.append("== INSTRUMENT CLUSTER DISPLAY ==\n")
        try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            var found = false
            for (d in dm.displays) {
                val name = d.name ?: ""
                if (name.contains(CLUSTER_SURFACE) || name.contains("fission", ignoreCase = true) ||
                    name.contains("xdja", ignoreCase = true)
                ) {
                    found = true
                    sb.append("cluster display present: id=").append(d.displayId)
                        .append(" name=").append(name)
                        .append(" flags=").append(d.flags)
                        .append(" state=").append(d.state).append('\n')
                }
            }
            if (!found) {
                sb.append("cluster display ").append(CLUSTER_SURFACE).append(" NOT present right now.\n")
                sb.append("(it may appear only when the cluster is in projection mode; not opened here)\n")
            }
        } catch (t: Throwable) {
            sb.append("could not list displays: ").append(t.javaClass.simpleName).append('\n')
        }
        sb.append('\n')
    }

    // --- helpers -------------------------------------------------------------

    private fun fileExists(path: String): String = try {
        if (File(path).isFile) "true" else "false"
    } catch (t: Throwable) {
        "unreadable (" + t.javaClass.simpleName + ")"
    }

    private fun isSafeGetter(m: Method): Boolean {
        if (m.parameterTypes.isNotEmpty() || Modifier.isStatic(m.modifiers)) return false
        val n = m.name
        if (!(n.startsWith("get") || n.startsWith("is"))) return false
        val lower = n.lowercase(Locale.ROOT)
        if (SKIP_WORDS.any { lower.contains(it) }) return false
        val t = m.returnType
        return t.isPrimitive || t == String::class.java || (t.isArray && t.componentType.isPrimitive)
    }

    private fun obtainInstance(cls: Class<*>, ctx: Context, sb: StringBuilder, executor: ExecutorService): Any? {
        val getInstance = cls.methods.firstOrNull {
            it.name == "getInstance" && Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.size == 1 && it.parameterTypes[0].isAssignableFrom(Context::class.java)
        } ?: run {
            sb.append("no static getInstance(Context)\n")
            return null
        }
        return try {
            executor.submit(Callable { getInstance.invoke(null, ctx) })
                .get(INSTANCE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            sb.append("getInstance failed: ").append(describe(t)).append('\n')
            null
        }
    }

    /** Reflectively replaces the private mContext field (walking up to AbsBYDAutoDevice). */
    private fun swapContext(device: Any, ctx: Context): Boolean {
        var cls: Class<*>? = device.javaClass
        while (cls != null) {
            try {
                val f: Field = cls.getDeclaredField("mContext")
                f.isAccessible = true
                f.set(device, ctx)
                return true
            } catch (e: NoSuchFieldException) {
                cls = cls.superclass
            } catch (t: Throwable) {
                return false
            }
        }
        return false
    }

    private fun callWithTimeout(target: Any, m: Method, executor: ExecutorService): String {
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

    private fun describe(t: Throwable): String {
        var e: Throwable = t
        while ((e is java.util.concurrent.ExecutionException ||
                e is java.lang.reflect.InvocationTargetException) && e.cause != null
        ) {
            e = e.cause!!
        }
        return "EXCEPTION " + e.javaClass.simpleName + ": " + (e.message ?: "").take(160)
    }
}
