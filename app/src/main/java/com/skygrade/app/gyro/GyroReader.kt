package com.skygrade.app.gyro

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest

/** What Gyroflow's engine found in a clip. */
data class GyroInfo(
    val found: Boolean,
    /** Steadies this clip. Only there if gyro data was found. */
    val stabiliser: Stabiliser? = null,
    /** The camera, for example "GoPro HERO6 Black". */
    val camera: String? = null,
    /** Raw gyro readings, or the direction readings that DJI cameras save instead. */
    val readings: Int = 0,
    val spanMs: Double = 0.0,
    val lensInClip: Boolean = false,
    /** Rows of time in ms and then three numbers: how fast the camera turned, or which way it pointed, in degrees. */
    val chart: List<DoubleArray> = emptyList(),
    /** For bug reports. */
    val problem: String? = null,
)

/** Kotlin's side of native/src/android.rs. */
internal object GyroNative {
    @JvmStatic external fun init(context: Context)
    @JvmStatic external fun open(fd: Int, name: String, points: Int): String
    @JvmStatic external fun configure(id: Long, settings: String): String
    @JvmStatic external fun frame(id: Long, timeUs: Long, buffer: ByteBuffer): Int
    @JvmStatic external fun lenses(id: Long, text: String): String
    @JvmStatic external fun close(id: Long)

    private var ready = false

    @Synchronized fun load(context: Context) {
        if (ready) return
        System.loadLibrary("skygrade_stab")
        init(context.applicationContext)
        ready = true
    }
}

class GyroReader(private val context: Context) {

    /** Reads the whole clip's gyro data, so call it off the main thread. Any problem counts as "no gyro data". Close the stabiliser when done. */
    fun read(uri: Uri, fileName: String, chartPoints: Int = 0): GyroInfo = try {
        GyroNative.load(context)
        // Gyroflow remembers clips by name, and picked files can share a name, so the address goes in front.
        val id = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        val json = context.contentResolver.openFileDescriptor(uri, "r")!!.use {
            GyroNative.open(it.fd, "/$id/$fileName", chartPoints)
        }
        parse(JSONObject(json))
    } catch (e: Exception) {
        failed(e)
    } catch (e: LinkageError) {
        failed(e) // The engine doesn't run on this phone. Everything else still does.
    }

    private fun failed(e: Throwable): GyroInfo {
        Log.w("SkyGrade", "Couldn't look for gyro data", e)
        return GyroInfo(found = false, problem = e.toString())
    }

    private fun parse(json: JSONObject): GyroInfo {
        val gyro = json.optInt("gyroReadings")
        return GyroInfo(
            found = json.has("id"),
            stabiliser = if (json.has("id")) Stabiliser(json.getLong("id")) else null,
            camera = json.optString("source").trim().takeUnless { it.isEmpty() || json.isNull("source") },
            readings = if (gyro > 0) gyro else json.optInt("orientationReadings"),
            spanMs = json.optDouble("spanMs", 0.0),
            lensInClip = json.optBoolean("lensInClip"),
            chart = rows(json.optJSONArray(if (gyro > 0) "chart" else "attitude")),
            problem = json.optString("error").ifEmpty { null },
        )
    }

    private fun rows(array: JSONArray?): List<DoubleArray> = List(array?.length() ?: 0) { i ->
        val row = array!!.getJSONArray(i)
        DoubleArray(row.length()) { row.optDouble(it) }
    }
}
