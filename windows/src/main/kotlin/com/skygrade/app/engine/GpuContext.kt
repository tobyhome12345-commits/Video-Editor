package com.skygrade.app.engine

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.skygrade.app.Log
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.Configuration
import org.lwjgl.system.FunctionProvider
import org.lwjgl.system.MemoryUtil
import java.io.File
import java.nio.ByteBuffer

/** The few functions that start OpenGL ES. On Windows they come from ANGLE, which runs it on top of Direct3D 11. */
@Suppress("FunctionName")
private interface Egl : Library {
    fun eglGetPlatformDisplay(platform: Int, display: Pointer?, attributes: LongArray): Pointer?
    fun eglInitialize(display: Pointer, major: IntArray, minor: IntArray): Int
    fun eglBindAPI(api: Int): Int
    fun eglChooseConfig(display: Pointer, attributes: IntArray, configs: Array<Pointer?>, size: Int, found: IntArray): Int
    fun eglCreateContext(display: Pointer, config: Pointer?, share: Pointer?, attributes: IntArray): Pointer?
    fun eglCreatePbufferSurface(display: Pointer, config: Pointer?, attributes: IntArray): Pointer?
    fun eglMakeCurrent(display: Pointer, draw: Pointer?, read: Pointer?, context: Pointer?): Int
    fun eglDestroyContext(display: Pointer, context: Pointer): Int
    fun eglDestroySurface(display: Pointer, surface: Pointer): Int
    fun eglGetProcAddress(name: String): Pointer?
    fun eglGetError(): Int
}

/**
 * Draws without a window, on the graphics card if there is one. Otherwise Windows' own software version of Direct3D
 * does the same work on the processor. The shaders are the Android app's either way, so the colours match.
 *
 * Belongs to the thread that made it.
 */
class GpuContext(preferSoftware: Boolean = false) : AutoCloseable {
    private val display: Pointer
    private val context: Pointer
    private val surface: Pointer

    /** The graphics card's name. */
    val name: String
    /** The processor does the drawing. */
    val software: Boolean

    init {
        var made: Triple<Pointer, Pointer, Pointer>? = null
        for (kind in if (preferSoftware || FORCE_SOFTWARE) listOf(SOFTWARE) else listOf(HARDWARE, SOFTWARE)) {
            made = runCatching { start(kind) }.onFailure { Log.w("No graphics on the ${if (kind === SOFTWARE) "processor" else "graphics card"}", it) }.getOrNull()
            if (made != null) break
        }
        val (d, c, s) = made ?: throw GpuException("This PC has no working graphics")
        display = d; context = c; surface = s
        synchronized(Companion) {
            if (!ready) {
                GLES.create(object : FunctionProvider {
                    override fun getFunctionAddress(functionName: ByteBuffer): Long = egl.eglGetProcAddress(MemoryUtil.memASCII(functionName)).address()
                })
                ready = true
            }
        }
        GLES.createCapabilities()
        name = GLES30.glGetString(GLES30.GL_RENDERER).orEmpty()
        software = Regex("Basic Render|SwiftShader|llvmpipe|WARP", RegexOption.IGNORE_CASE).containsMatchIn(name)
    }

    private fun start(attributes: LongArray): Triple<Pointer, Pointer, Pointer> {
        fun ok(result: Any?, step: String) { if (result == null || result == 0) throw GpuException("$step: 0x${egl.eglGetError().toString(16)}") }
        val display = egl.eglGetPlatformDisplay(0x3202, null, attributes).also { ok(it, "display") }!!
        ok(egl.eglInitialize(display, IntArray(1), IntArray(1)), "initialise")
        egl.eglBindAPI(0x30A0) // OpenGL ES
        val configs = arrayOfNulls<Pointer>(1)
        val wanted = intArrayOf(0x3033, 1 /* pbuffer */, 0x3040, 0x40 /* ES 3 */, 0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3038)
        ok(egl.eglChooseConfig(display, wanted, configs, 1, IntArray(1)), "config")
        val context = egl.eglCreateContext(display, configs[0], null, intArrayOf(0x3098, 3, 0x3038)).also { ok(it, "context") }!!
        val surface = egl.eglCreatePbufferSurface(display, configs[0], intArrayOf(0x3057, 16, 0x3056, 16, 0x3038)).also { ok(it, "surface") }!!
        ok(egl.eglMakeCurrent(display, surface, surface, context), "current")
        return Triple(display, context, surface)
    }

    override fun close() {
        GLES.setCapabilities(null)
        egl.eglMakeCurrent(display, null, null, null)
        egl.eglDestroySurface(display, surface)
        egl.eglDestroyContext(display, context)
    }

    companion object {
        private var ready = false
        /** For trying out PCs without a graphics card. */
        private val FORCE_SOFTWARE = System.getProperty("skygrade.software") == "true"

        private const val TYPE = 0x3203L
        private const val DEVICE = 0x3209L
        private const val END = 0x3038L
        private val windows = Platform.isWindows()
        // Direct3D 11 on Windows. Other systems only run this for development.
        private val HARDWARE = if (windows) longArrayOf(TYPE, 0x3208, DEVICE, 0x320A, END) else longArrayOf(TYPE, 0x3450, END)
        private val SOFTWARE = if (windows) longArrayOf(TYPE, 0x3208, DEVICE, 0x320B, END) else longArrayOf(TYPE, 0x3450, DEVICE, 0x3487, END)

        private val egl: Egl by lazy {
            Configuration.OPENGLES_EXPLICIT_INIT.set(true)
            val file = Natives.find(if (windows) "av_libglesv2.dll" else "libEGL.so")
            // In this build of ANGLE both halves are one file, where these functions start with EGL_.
            val names = FunctionMapper { _, method -> if (windows) "EGL_" + method.name.removePrefix("egl") else method.name }
            Native.load(file.path, Egl::class.java, mapOf(Library.OPTION_FUNCTION_MAPPER to names))
        }

        private fun Pointer?.address() = Pointer.nativeValue(this)
    }
}

class GpuException(message: String) : Exception(message)

/** Where the app's own libraries are. */
object Natives {
    /** Next to the installed app, or where the build put them. */
    private val folders = listOfNotNull(System.getProperty("compose.application.resources.dir"), System.getProperty("skygrade.natives")).map(::File)

    fun find(name: String): File = folders.map { File(it, name) }.firstOrNull { it.exists() }
        ?: throw GpuException("$name is missing from $folders")
}
