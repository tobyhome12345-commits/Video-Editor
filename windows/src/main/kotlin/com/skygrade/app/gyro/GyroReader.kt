package com.skygrade.app.gyro

import com.skygrade.app.Log
import com.skygrade.app.engine.Natives
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/** What Gyroflow's engine found in a clip. */
data class GyroInfo(
    val found: Boolean,
    /** Steadies this clip. Only there if gyro data was found. */
    val stabiliser: Stabiliser? = null,
    /** The camera, for example "GoPro HERO6 Black". */
    val camera: String? = null,
    /** For bug reports. */
    val problem: String? = null,
)

/** Kotlin's side of windows/native/src/lib.rs. */
internal object GyroNative {
    @JvmStatic external fun open(path: String, name: String, points: Int): String
    @JvmStatic external fun configure(id: Long, settings: String): String
    @JvmStatic external fun frame(id: Long, timeUs: Long, buffer: ByteBuffer): Int
    @JvmStatic external fun lenses(id: Long, text: String): String
    @JvmStatic external fun close(id: Long)

    private var ready = false

    @Synchronized fun load() {
        if (ready) return
        System.load(Natives.find(System.mapLibraryName("skygrade_desktop")).absolutePath)
        ready = true
    }
}

object GyroReader {
    /** Reads the whole clip's gyro data, so call it off the main thread. Any problem counts as "no gyro data". Close the stabiliser when done. */
    fun read(file: File): GyroInfo = try {
        GyroNative.load()
        // Gyroflow remembers clips by name, and files can share a name, so the address goes in front.
        val id = MessageDigest.getInstance("SHA-256").digest(file.absolutePath.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        val json = JSONObject(GyroNative.open(file.absolutePath, "/$id/${file.name}", 0))
        GyroInfo(
            found = json.has("id"),
            stabiliser = if (json.has("id")) Stabiliser(json.getLong("id")) else null,
            camera = json.optString("source").trim().takeUnless { it.isEmpty() || json.isNull("source") },
            problem = json.optString("error").ifEmpty { null },
        )
    } catch (e: Exception) {
        failed(e)
    } catch (e: LinkageError) {
        failed(e) // The engine doesn't run on this PC. Everything else still does.
    }

    private fun failed(e: Throwable): GyroInfo {
        Log.w("Couldn't look for gyro data", e)
        return GyroInfo(found = false, problem = e.toString())
    }
}
