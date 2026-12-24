package com.skygrade.app.grade

import com.skygrade.app.gyro.Stabiliser

/** The part of the clip to keep, in milliseconds. */
data class Trim(val start: Long, val end: Long) {
    val length get() = end - start
}

/** One look turning into the next. [amount] goes from 0 (all [from]) to 1 (all [to]). */
class LutFade(val to: CubeLut?, val from: CubeLut? = null, val amount: Float = 1f)

/** Steadies a clip along the path that [stabiliser] worked out, with Gyroflow's [shader] code for its lens. */
class Steady(val stabiliser: Stabiliser, val shader: String)

/** What the graphics thread reads for every frame. The same as in the Android app's GradeEffect.kt. */
class GradeSettings {
    @Volatile var fade: LutFade = LutFade(null)

    var lut: CubeLut?
        get() = fade.to
        set(value) { fade = LutFade(value) }

    @Volatile var adjustments: Adjustments = Adjustments()

    /** True for HDR clips. LUTs and sliders aren't made for them. */
    @Volatile var bypass: Boolean = false

    /** Where "before" ends and "after" starts, from 0 (all after) to 1 (all before). Export keeps this at 0. */
    @Volatile var split: Float = 0f

    /** Null leaves the camera's movement alone. */
    @Volatile var steady: Steady? = null

    /** Fail instead of using a shaky frame. For exports, where nobody is watching. */
    var strict: Boolean = false

    /** Counts drawn frames, so an animation on a paused clip never asks for more than the PC can draw. */
    @Volatile var drawn: Int = 0
}
