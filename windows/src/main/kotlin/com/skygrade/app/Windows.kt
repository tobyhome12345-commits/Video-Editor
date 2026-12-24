package com.skygrade.app

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.Desktop
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.Window
import java.io.File
import kotlin.concurrent.thread

/** The few things that only Windows itself can do. All of them are extras, so none of them can stop the app. */
@Suppress("FunctionName")
object Windows {
    private interface User32 : Library {
        fun SystemParametersInfoW(action: Int, param: Int, value: IntByReference, change: Int): Boolean
        fun GetWindowLongW(window: Pointer, index: Int): Int
        fun SetWindowLongW(window: Pointer, index: Int, value: Int): Int
        fun GetWindowRect(window: Pointer, area: Pointer): Boolean
        fun SetWindowPos(window: Pointer, after: Pointer?, x: Int, y: Int, width: Int, height: Int, flags: Int): Boolean
        fun ShowWindow(window: Pointer, how: Int): Boolean
        fun IsZoomed(window: Pointer): Boolean
        fun MonitorFromWindow(window: Pointer, otherwise: Int): Pointer
        fun GetMonitorInfoW(monitor: Pointer, info: Pointer): Boolean
    }
    private interface Kernel32 : Library { fun SetThreadExecutionState(flags: Int): Int }
    private interface Dwm : Library { fun DwmSetWindowAttribute(window: Pointer, attribute: Int, value: IntByReference, size: Int): Int }

    private interface ComDlg32 : Library { fun GetOpenFileNameW(request: Pointer): Boolean; fun CommDlgExtendedError(): Int }
    private interface Ole32 : Library { fun CoInitializeEx(reserved: Pointer?, kind: Int): Int; fun CoUninitialize() }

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

    /** The window's style and place from before full screen. */
    private var normal: Pair<Int, IntArray>? = null
    private var wasMaximised = false

    /** Covers the whole monitor that the window is on, without a title bar. False if Windows didn't let it. */
    fun fullScreen(window: Window): Boolean = attempt(false) {
        val handle = Native.getWindowPointer(window)
        // A maximised window can't be moved.
        wasMaximised = user.IsZoomed(handle)
        if (wasMaximised) user.ShowWindow(handle, 9)
        val area = Memory(16)
        val info = Memory(40).also { it.clear(); it.setInt(0, 40) }
        if (!user.GetWindowRect(handle, area) || !user.GetMonitorInfoW(user.MonitorFromWindow(handle, 2), info)) return@attempt false
        val style = user.GetWindowLongW(handle, -16)
        normal = style to area.getIntArray(0, 4)
        user.SetWindowLongW(handle, -16, style and (0x00C00000 or 0x00040000).inv()) // No title bar, no edges
        place(handle, info.getIntArray(4, 4))
    }

    fun leaveFullScreen(window: Window) = attempt(false) {
        val (style, area) = normal ?: return@attempt false
        normal = null
        val handle = Native.getWindowPointer(window)
        user.SetWindowLongW(handle, -16, style)
        place(handle, area)
        if (wasMaximised) user.ShowWindow(handle, 3)
        true
    }

    /** Also tells the window that its frame changed. */
    private fun place(handle: Pointer, area: IntArray) =
        user.SetWindowPos(handle, null, area[0], area[1], area[2] - area[0], area[3] - area[1], 0x20 or 0x4 or 0x200)

    /** Shows an export on the taskbar button. Null takes it away again. */
    fun taskbar(window: Window, progress: Float?) = attempt(Unit) {
        if (!Taskbar.isTaskbarSupported()) return
        val bar = Taskbar.getTaskbar()
        bar.setWindowProgressState(window, if (progress == null) Taskbar.State.OFF else Taskbar.State.NORMAL)
        if (progress != null) bar.setWindowProgressValue(window, (progress * 100).toInt())
    }

    /** Flashes the taskbar button if the user is busy with something else. */
    fun attention(window: Window) = attempt(Unit) { if (!window.isActive) Taskbar.getTaskbar().requestWindowUserAttention(window) }

    /** Windows' own file window. Java's looks like the one from Windows XP. Null means that it didn't work, and empty that nothing was chosen. */
    fun pickFiles(owner: Window, title: String, folder: File, pattern: String, many: Boolean): List<File>? = attempt(null) {
        val dialogs = Native.load("comdlg32", ComDlg32::class.java)
        val ole = Native.load("ole32", Ole32::class.java)
        val handle = Native.getWindowPointer(owner)
        fun text(value: String) = Memory((value.length + 1) * 2L).also { it.setWideString(0, value) }
        // Pairs of a name and a pattern, each ending in a zero, with one more zero at the end.
        val filter = (if ("cube" in pattern) "LUTs" else "Videos") + "\u0000$pattern\u0000All files\u0000*.*\u0000\u0000"
        val types = Memory(filter.length * 2L).also { it.write(0, filter.toCharArray(), 0, filter.length) }
        val names = Memory(65536L * 2).also { it.clear() }
        val start = text(folder.absolutePath); val heading = text(title)
        // OPENFILENAMEW, as it is on 64-bit Windows.
        val request = Memory(152).also {
            it.clear()
            it.setInt(0, 152); it.setPointer(8, handle); it.setPointer(24, types); it.setInt(44, 1)
            it.setPointer(48, names); it.setInt(56, 65536); it.setPointer(80, start); it.setPointer(88, heading)
            // Explorer style, only files that exist, no "read only" box, and leave the current folder alone.
            it.setInt(96, 0x80000 or 0x1000 or 0x800 or 0x4 or 0x8 or (if (many) 0x200 else 0))
        }
        var chosen: List<File>? = null
        // On a thread of its own, so the app behind it keeps drawing.
        val loop = Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
        thread(name = "File window") {
            try {
                val ready = ole.CoInitializeEx(null, 2) >= 0
                try {
                    if (dialogs.GetOpenFileNameW(request)) {
                        // One full path, or a folder and then names.
                        val parts = String(names.getCharArray(0, 65536)).substringBefore("\u0000\u0000").split('\u0000')
                        chosen = if (parts.size == 1) listOf(File(parts[0])) else parts.drop(1).map { File(parts[0], it) }
                    } else if (dialogs.CommDlgExtendedError() == 0) chosen = emptyList()
                } finally { if (ready) ole.CoUninitialize() }
            } catch (e: Throwable) {
                Log.w("No file window", e)
            } finally {
                // It has to be running before it can end.
                java.awt.EventQueue.invokeLater { loop.exit() }
            }
        }
        loop.enter()
        java.lang.ref.Reference.reachabilityFence(listOf(types, names, start, heading, request))
        chosen
    }

    fun open(file: File) { runCatching { Desktop.getDesktop().open(file) }.onFailure { Log.w("Couldn't open $file", it) } }

    fun showInFolder(file: File) {
        if (Platform.isWindows()) runCatching { ProcessBuilder("explorer.exe", "/select,\"${file.absolutePath}\"").start() }
        else open(file.parentFile)
    }
}
