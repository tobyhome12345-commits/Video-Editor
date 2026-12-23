package com.skygrade.app.gyro

import android.content.Context
import androidx.core.content.edit

/** Remembers how the user likes things stabilised, also after closing the app. */
class StabStore(context: Context) {
    private val saved = context.getSharedPreferences("stabilise", Context.MODE_PRIVATE)

    var on: Boolean
        get() = saved.getBoolean("on", false)
        set(value) = saved.edit { putBoolean("on", value) }

    var settings: StabSettings
        get() = StabSettings(saved.getFloat("smoothness", 0.5f), saved.getBoolean("level", false), saved.getBoolean("steadyZoom", false))
        set(value) = saved.edit {
            putFloat("smoothness", value.smoothness)
            putBoolean("level", value.levelHorizon)
            putBoolean("steadyZoom", value.steadyZoom)
        }

    /** The lens picked last time for this kind of camera. */
    fun lens(camera: String?): String? = saved.getString("lens:$camera", null)

    fun setLens(camera: String?, id: String) = saved.edit { putString("lens:$camera", id) }
}
