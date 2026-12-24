package com.skygrade.app

import com.skygrade.app.gyro.StabSettings
import java.io.File
import java.util.Properties

/** What the app remembers after closing. A small text file next to the LUTs. */
class Saved(private val file: File) {
    private val values = Properties().apply { runCatching { file.inputStream().use(::load) } }

    operator fun get(key: String): String? = synchronized(values) { values.getProperty(key) }

    operator fun set(key: String, value: Any?) = synchronized(values) {
        if (value == null) values.remove(key) else values.setProperty(key, value.toString())
        runCatching {
            val temp = File(file.path + ".tmp")
            temp.outputStream().use { values.store(it, "SkyGrade") }
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        Unit
    }
}

/** Remembers how the user likes things stabilised, also after closing the app. */
class StabStore(private val saved: Saved) {
    var on: Boolean
        get() = saved["stab.on"] == "true"
        set(value) { saved["stab.on"] = value }

    var settings: StabSettings
        get() = StabSettings(saved["stab.smoothness"]?.toFloatOrNull() ?: 0.5f, saved["stab.level"] == "true", saved["stab.steadyZoom"] == "true")
        set(value) {
            saved["stab.smoothness"] = value.smoothness
            saved["stab.level"] = value.levelHorizon
            saved["stab.steadyZoom"] = value.steadyZoom
        }

    /** The lens picked last time for this kind of camera. */
    fun lens(camera: String?): String? = saved["lens:$camera"]
    fun setLens(camera: String?, id: String) { saved["lens:$camera"] = id }
}
