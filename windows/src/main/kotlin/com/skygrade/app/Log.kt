package com.skygrade.app

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import java.io.File
import java.time.LocalDateTime

/** A small log for bug reports. It stays on this PC. */
object Log {
    private val file by lazy {
        File(AppFolders.data, "log.txt").also { runCatching { if (it.length() > 1_000_000) it.delete() } }
    }

    fun i(text: String) = write("I", text, null)
    fun w(text: String, e: Throwable? = null) = write("W", text, e)
    fun e(text: String, e: Throwable? = null) = write("E", text, e)

    @Synchronized private fun write(level: String, text: String, e: Throwable?) {
        val line = "${LocalDateTime.now()} $level $text" + if (e == null) "" else "\n" + e.stackTraceToString()
        println(line)
        runCatching { file.appendText(line + "\n") }
    }
}

object AppFolders {
    /** LUTs, settings and previews. Tests use a folder of their own. */
    val data: File by lazy {
        val home = System.getProperty("skygrade.data") ?: System.getenv("LOCALAPPDATA")?.let { "$it\\SkyGrade\\Data" }
            ?: (System.getProperty("user.home") + "/.skygrade")
        File(home).also { it.mkdirs() }
    }

    /** Where finished videos go: a SkyGrade folder in Videos, like the album on the phone. */
    val exports: File
        get() = File(System.getProperty("skygrade.exports") ?: (videos.path + File.separator + "SkyGrade"))

    val videos: File get() = known(KnownFolders.FOLDERID_Videos, "Videos")
    val downloads: File get() = known(KnownFolders.FOLDERID_Downloads, "Downloads")

    /** Asks Windows, because people move these folders to another drive or OneDrive. */
    private fun known(id: Guid.GUID, name: String): File =
        if (Platform.isWindows()) runCatching { File(Shell32Util.getKnownFolderPath(id)) }.getOrElse { File(System.getProperty("user.home"), name) }
        else File(System.getProperty("user.home"), name)
}
