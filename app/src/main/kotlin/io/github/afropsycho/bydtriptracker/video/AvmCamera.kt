// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
// Vibe coded by AfroPsycho with Claude (Anthropic).
//
// How the camera classes of the firmware are opened follows OverDrive, Copyright (c) 2026 Yash Srivastava,
// used under the MIT licence (see "Licences" in the app).
package io.github.afropsycho.bydtriptracker.video

import android.graphics.SurfaceTexture
import android.view.Surface
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * The surround view cameras, through the camera class built into the head unit's firmware. They come
 * as one wide picture with the four views side by side. Nothing but the preview is used.
 */
class AvmCamera private constructor(private val camera: Any, val id: Int) {
    private var attached: Surface? = null
    val width: Int get() = number("getPreviewWidth")
    val height: Int get() = number("getPreviewHeight")

    private fun number(getter: String): Int = (call(getter) as? Number)?.toInt() ?: 0

    /** Starts sending pictures to [surface]. Throws when the firmware refuses. */
    fun start(surface: Surface, texture: SurfaceTexture, fps: Int) {
        call("setCameraFps", Int::class.javaPrimitiveType!! to fps)
        val two = find(camera.javaClass, "addPreviewSurface", Surface::class.java, Int::class.javaPrimitiveType!!)
        val one = find(camera.javaClass, "addPreviewSurface", Surface::class.java)
        val set = find(camera.javaClass, "setTexture", SurfaceTexture::class.java, Int::class.javaPrimitiveType!!)
        val answer = when {
            two != null -> invoke(two, camera, surface, 0)
            one != null -> invoke(one, camera, surface)
            set != null -> invoke(set, camera, texture, 0)
            else -> throw IllegalStateException("no way to attach a surface")
        }
        if (answer == false) throw IllegalStateException("the surface was refused")
        attached = surface
        val start = find(camera.javaClass, "startPreview") ?: throw IllegalStateException("no startPreview")
        if (invoke(start, camera) == false) throw IllegalStateException("the preview did not start")
    }

    fun close() {
        attached?.let { s ->
            try {
                call("rmPreviewSurface", Surface::class.java to s, Int::class.javaPrimitiveType!! to 0)
                call("stopPreview")
            } catch (_: Throwable) {
            }
        }
        attached = null
        try {
            call("close")
        } catch (_: Throwable) {
        }
    }

    /** Calls a method that may be missing. Errors inside it do not matter either. */
    private fun call(name: String, vararg args: Pair<Class<*>, Any>): Any? = try {
        find(camera.javaClass, name, *args.map { it.first }.toTypedArray())?.let { invoke(it, camera, *args.map { a -> a.second }.toTypedArray()) }
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val CLASS = "android.hardware.AVMCamera"
        private const val INFO = "android.hardware.BmmCameraInfo"
        private const val JAR = "/system/framework/bmmcamera.jar"

        private val loader: ClassLoader? by lazy {
            val own = AvmCamera::class.java.classLoader
            try {
                Class.forName(CLASS, false, own)
                own
            } catch (_: Throwable) {
                try {
                    if (File(JAR).exists()) PathClassLoader(JAR, own).also { Class.forName(CLASS, false, it) } else null
                } catch (_: Throwable) {
                    null
                }
            }
        }

        /** Whether this firmware has the class at all. */
        val exists: Boolean get() = loader != null

        private fun find(c: Class<*>, name: String, vararg types: Class<*>): Method? {
            var k: Class<*>? = c
            while (k != null) {
                try {
                    return k.getDeclaredMethod(name, *types).apply { isAccessible = true }
                } catch (_: NoSuchMethodException) {
                    k = k.superclass
                }
            }
            return null
        }

        private fun invoke(m: Method, on: Any?, vararg args: Any): Any? = try {
            m.invoke(on, *args)
        } catch (e: InvocationTargetException) {
            throw e.cause ?: e
        }

        /**
         * The firmware keeps its list of cameras in a property that only apps may read. Started over ADB the list
         * stays empty and every number is turned down before the camera is even asked. What the app finds on this
         * car, the surround view under number 0, is put there then.
         */
        private fun fillList(l: ClassLoader) {
            try {
                val c = Class.forName(INFO, true, l)
                // Lets the firmware fill it by itself first.
                find(c, "isValidCamera", Int::class.javaPrimitiveType!!)?.let { if (Modifier.isStatic(it.modifiers)) invoke(it, null, 0) }
                @Suppress("UNCHECKED_CAST")
                val valid = c.getDeclaredField("mValidCamera").apply { isAccessible = true }.get(null) as? MutableList<String> ?: return
                if (valid.isNotEmpty()) return
                c.getDeclaredField("mPanoCameraHId").apply { isAccessible = true }.setInt(null, 0)
                valid.add("pano_h")
            } catch (_: Throwable) {
                // Another firmware. Opening tells what is wrong.
            }
        }

        /** The numbers to try: what the firmware calls its surround view, then the ones seen on this car and its relatives. */
        private fun ids(l: ClassLoader): List<Int> {
            val named = listOf("pano_h", "pano_l", "apa", "byd_apa").mapNotNull { name ->
                try {
                    val c = Class.forName(INFO, true, l)
                    val m = find(c, "getCameraId", String::class.java) ?: return@mapNotNull null
                    (invoke(m, if (Modifier.isStatic(m.modifiers)) null else c.getDeclaredConstructor().newInstance(), name) as? Number)?.toInt()?.takeIf { it >= 0 }
                } catch (_: Throwable) {
                    null
                }
            }
            return (named + listOf(0, 1)).distinct()
        }

        /** Opens the first one that lets itself be opened. Throws with the reasons when none does. */
        fun open(): AvmCamera {
            val l = loader ?: throw IllegalStateException("this head unit has no $CLASS")
            fillList(l)
            val why = ArrayList<String>()
            for (id in ids(l)) {
                try {
                    return AvmCamera(openOne(Class.forName(CLASS, true, l), id), id)
                } catch (e: Throwable) {
                    why.add("$id: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            throw IllegalStateException(why.joinToString("; "))
        }

        private fun openOne(c: Class<*>, id: Int): Any {
            val number = Int::class.javaPrimitiveType!!
            val factory = find(c, "open", number)
            if (factory != null && Modifier.isStatic(factory.modifiers)) invoke(factory, null, id)?.let { return it }
            val two = try {
                c.getDeclaredConstructor(number, number)
            } catch (_: NoSuchMethodException) {
                null
            }
            val made = try {
                c.getDeclaredConstructor(number).apply { isAccessible = true }.newInstance(id)
            } catch (_: NoSuchMethodException) {
                (two ?: throw IllegalStateException("no constructor")).apply { isAccessible = true }.newInstance(id, 0)
            } catch (e: InvocationTargetException) {
                throw e.cause ?: e
            }
            val open = find(c, "open") ?: throw IllegalStateException("no open()")
            if (invoke(open, made) == false) {
                find(c, "close")?.let { m -> try { invoke(m, made) } catch (_: Throwable) { } }
                throw IllegalStateException("busy or refused")
            }
            return made
        }
    }
}
