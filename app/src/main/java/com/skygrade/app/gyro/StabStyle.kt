package com.skygrade.app.gyro

/** Ready-made settings. They were tuned with native/examples/styles.rs, which flies a made-up drone through them. */
enum class StabStyle(val label: String, private val setup: StabSettings) {
    /** Gyroflow's own settings. */
    Natural("Natural", StabSettings()),
    /** Slow and floaty, also in turns, for some extra zoom. */
    Cinematic("Cinematic", StabSettings(smoothness = 0.8f, fastMoves = 0.8f, zoomLimit = 50)),
    /** Leans into turns as far as the drone did. */
    Fpv("FPV", StabSettings(smoothness = 0.4f, leaning = 0.4f)),
    Level("Locked level", StabSettings(levelHorizon = true));

    /** [now] in this style. What belongs to the clip or the lens stays how it is. */
    fun with(now: StabSettings) = setup.copy(
        steadyZoom = now.steadyZoom, gyroDelayMs = now.gyroDelayMs, lensLook = now.lensLook, straighten = now.straighten,
    )

    companion object {
        /** The style that [now] is, whatever its smoothness. Null once something else about it has been changed. */
        fun of(now: StabSettings): StabStyle? {
            // How level it is doesn't matter while that's off.
            val seen = if (now.levelHorizon) now else now.copy(levelAmount = 1f)
            return entries.firstOrNull { it.with(seen).copy(smoothness = seen.smoothness) == seen }
        }
    }
}
