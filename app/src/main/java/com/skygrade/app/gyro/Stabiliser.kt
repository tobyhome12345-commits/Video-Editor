package com.skygrade.app.gyro

import org.json.JSONObject
import java.nio.ByteBuffer

/** What the user can set. The defaults are Gyroflow's own. */
data class StabSettings(
    val smoothness: Float = 0.5f,
    val levelHorizon: Boolean = false,
    /** One zoom for the whole clip, instead of one that follows what each moment needs. */
    val steadyZoom: Boolean = false,
    /** For cameras whose gyro clock isn't lined up with the video. Belongs to one clip, so it isn't remembered. */
    val gyroDelayMs: Int = 0,
    /** How much of the tilt goes away with [levelHorizon] on. */
    val levelAmount: Float = 1f,
    /** How smooth each kind of movement is, next to [smoothness]: 0 follows the drone, 1 is the same, 2 is twice as smooth. */
    val turning: Float = 1f,
    val tilting: Float = 1f,
    val leaning: Float = 1f,
    /** How smooth it stays while the drone moves fast. */
    val fastMoves: Float = 0.5f,
    /** How far it may zoom in, in percent. */
    val zoomLimit: Int = 30,
    val lensLook: LensLook = LensLook.Straight,
    /** Degrees clockwise. Belongs to one clip too. */
    val straighten: Float = 0f,
)

/** How the picture of a wide lens is flattened. [id] is Gyroflow's. */
enum class LensLook(val label: String, val id: Int) {
    Straight("Straight", 0), Balanced("Balanced", 1), Curvy("Curvy", 2)
}

data class Lens(val id: String, val name: String, val official: Boolean)

/** How a clip will be steadied. */
data class StabResult(
    /** Gyroflow's shader code for this lens. */
    val shader: String = "",
    val lens: String = "",
    val lensInClip: Boolean = false,
    /** How far it zooms in to hide the edges, from the least to the most. 1 is no zoom. */
    val zoom: ClosedFloatingPointRange<Double> = 1.0..1.0,
    /** Whether the camera lined up the gyro's clock with the video. */
    val aligned: Boolean = true,
    /** The clip doesn't say which lens it was filmed with, and the camera isn't on Gyroflow's list either. */
    val needsLens: Boolean = false,
    val problem: String? = null,
)

/** Kotlin's side of native/src/clip.rs. Can be used from any thread, also after [close], when it just does nothing. */
class Stabiliser internal constructor(private val id: Long) {

    /** Works out the smooth camera path. Takes a moment on long clips. Frames keep using the old path until it's done. */
    fun configure(settings: StabSettings, lens: String?): StabResult {
        val json = JSONObject(GyroNative.configure(id, JSONObject()
            .put("smoothness", settings.smoothness.toDouble()).put("levelHorizon", settings.levelHorizon)
            .put("steadyZoom", settings.steadyZoom).put("gyroDelayMs", settings.gyroDelayMs)
            .put("levelAmount", settings.levelAmount.toDouble()).put("turning", settings.turning.toDouble())
            .put("tilting", settings.tilting.toDouble()).put("leaning", settings.leaning.toDouble())
            .put("fastMoves", settings.fastMoves.toDouble()).put("zoomLimit", settings.zoomLimit)
            .put("lensLook", settings.lensLook.id).put("straighten", settings.straighten.toDouble()).put("lens", lens ?: JSONObject.NULL)
            .toString()))
        return StabResult(
            shader = json.optString("shader"),
            lens = json.optString("lens"),
            lensInClip = json.optBoolean("lensInClip"),
            zoom = json.optDouble("leastZoom", 1.0)..json.optDouble("mostZoom", 1.0),
            aligned = json.optBoolean("aligned", true),
            needsLens = json.optBoolean("needsLens"),
            problem = json.optString("error").ifEmpty { null },
        )
    }

    /** Fills [buffer] for the frame shown at [timeUs], and returns how many rows follow the header. 0 means it can't. */
    fun frame(timeUs: Long, buffer: ByteBuffer): Int = GyroNative.frame(id, timeUs, buffer)

    /** Lens profiles from Gyroflow's list with all the words in [text]. */
    fun lenses(text: String): List<Lens> {
        val found = JSONObject(GyroNative.lenses(id, text)).optJSONArray("lenses") ?: return emptyList()
        return List(found.length()) { i -> found.getJSONObject(i).let { Lens(it.getString("id"), it.getString("name"), it.getBoolean("official")) } }
    }

    fun close() = GyroNative.close(id)

    companion object {
        /** Floats before the rows in the buffer for [frame]. */
        const val HEADER = 64
    }
}
