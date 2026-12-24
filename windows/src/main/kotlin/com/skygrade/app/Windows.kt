package com.skygrade.app

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.Desktop
import java.awt.Taskbar
import java.awt.Window
import java.io.File

/** The few things that only Windows itself can do. All of them are extras, so none of them can stop the app. */
@Suppress("FunctionName")
object Windows {
    private interface User32 : Library { fun SystemParametersInfoW(action: Int, param: Int, value: IntByReference, change: Int): Boolean }
    private interface Kernel32 : Library { fun SetThreadExecutionState(flags: Int): Int }
    private interface Dwm : Library { fun DwmSetWindowAttribute(window: Pointer, attribute: Int, value: IntByReference, size: Int): Int }

    private inline fun <T> attempt(otherwise: T, work: () -> T): T =
        if (!Platform.isWindows()) otherwise else try { work() } catch (_: Exception) { otherwise } catch (_: LinkageError) { otherwise }

    private val user by lazy { Native.load("user32", User32::class.java) }
    private val kernel by lazy { Native.load("kernel32", Kernel32::class.java) }
    private val dwm by lazy { Native.load("dwmapi", Dwm::class.java) }

    /** Settings > Accessibility > Visual effects > Animation effects. */
    fun animations(): Boolean = System.getProperty("skygrade.animations") != "off" && attempt(true) {
        val on = IntByReference(1)
        user.SystemParametersInfoW(0x1042, 0, on, 0)
        on.value != 0
    }

    /** Keeps the PC from going to sleep, and the screen on too if [screen]. Always call it from the same thread. */
    fun stayAwake(on: Boolean, screen: Boolean) = attempt(Unit) {
        val always = 0x80000000.toInt()
        kernel.SetThreadExecutionState(if (!on) always else always or 1 or (if (screen) 2 else 0))
    }

    /** Makes the title bar one with the app. */
    fun darkTitleBar(window: Window) = attempt(Unit) {
        val handle = Native.getWindowPointer(window)
        dwm.DwmSetWindowAttribute(handle, 20, IntByReference(1), 4)
        dwm.DwmSetWindowAttribute(handle, 35, IntByReference(0x0B0908), 4) // Ink, with blue first
    }

    /** Shows an export on the taskbar button. Null takes it away again. */
    fun taskbar(window: Window, progress: Float?) = attempt(Unit) {
        if (!Taskbar.isTaskbarSupported()) return
        val bar = Taskbar.getTaskbar()
        bar.setWindowProgressState(window, if (progress == null) Taskbar.State.OFF else Taskbar.State.NORMAL)
        if (progress != null) bar.setWindowProgressValue(window, (progress * 100).toInt())
    }

    /** Flashes the taskbar button if the user is busy with something else. */
    fun attention(window: Window) = attempt(Unit) { if (!window.isActive) Taskbar.getTaskbar().requestWindowUserAttention(window) }

    fun open(file: File) { runCatching { Desktop.getDesktop().open(file) }.onFailure { Log.w("Couldn't open $file", it) } }

    fun showInFolder(file: File) {
        if (Platform.isWindows()) runCatching { ProcessBuilder("explorer.exe", "/select,\"${file.absolutePath}\"").start() }
        else open(file.parentFile)
    }
}
