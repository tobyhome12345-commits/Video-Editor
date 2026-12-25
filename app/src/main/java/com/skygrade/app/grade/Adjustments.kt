package com.skygrade.app.grade

import kotlin.math.abs
import kotlin.math.roundToInt

/** The sliders. [step] is the smallest change that shows in the number next to the slider. */
enum class Tool(val label: String, val min: Float, val max: Float, val default: Float, private val step: Float) {
    /** How much of the LUT to mix in. */
    Strength("Strength", 0f, 1f, 1f, 0.01f),

    /** In stops, like on a camera: +1 is twice as much light. */
    Exposure("Exposure", -3f, 3f, 0f, 0.1f),
    Contrast("Contrast", -1f, 1f, 0f, 0.01f),
    Saturation("Saturation", -1f, 1f, 0f, 0.01f),

    /** Below zero is cooler, so bluer. */
    Warmth("Warmth", -1f, 1f, 0f, 0.01f),
    Highlights("Highlights", -1f, 1f, 0f, 0.01f),
    Shadows("Shadows", -1f, 1f, 0f, 0.01f),

    /** Dark corners, which close in to a round view at the end. */
    Vignette("Vignette", 0f, 1f, 0f, 0.01f),

    /** Bright things spill soft light over what's around them. */
    Glow("Glow", 0f, 1f, 0f, 0.01f);

    /** Whether it only goes one way from the left end, instead of both ways from the middle. */
    val oneWay get() = min == 0f

    /** Rounds to a tidy number, and makes it easy to land exactly on "no change". */
    fun snap(value: Float): Float {
        val tidy = ((value / step).roundToInt() * step).coerceIn(min, max)
        return if (abs(tidy - default) < (max - min) * 0.012f) default else tidy
    }

    fun text(value: Float): String {
        val n = (value / step).roundToInt()
        val sign = if (n > 0) "+" else if (n < 0) "\u2212" else ""
        return when (this) {
            Strength -> "$n%"
            Vignette, Glow -> "$n"
            Exposure -> "$sign${abs(n) / 10}.${abs(n) % 10}"
            else -> "$sign${abs(n)}"
        }
    }
}

/** Where every slider sits. Never changed in place, so the GPU thread always sees a matching set. */
data class Adjustments(
    val strength: Float = Tool.Strength.default,
    val exposure: Float = Tool.Exposure.default,
    val contrast: Float = Tool.Contrast.default,
    val saturation: Float = Tool.Saturation.default,
    val warmth: Float = Tool.Warmth.default,
    val highlights: Float = Tool.Highlights.default,
    val shadows: Float = Tool.Shadows.default,
    val vignette: Float = Tool.Vignette.default,
    val glow: Float = Tool.Glow.default,
    val mix: ColourMix = ColourMix(),
) {
    /** Whether the sliders change the picture by themselves. Strength only matters with a LUT. */
    val active get() = mix.active || Tool.entries.any { it != Tool.Strength && this[it] != 0f }

    operator fun get(tool: Tool) = when (tool) {
        Tool.Strength -> strength
        Tool.Exposure -> exposure
        Tool.Contrast -> contrast
        Tool.Saturation -> saturation
        Tool.Warmth -> warmth
        Tool.Highlights -> highlights
        Tool.Shadows -> shadows
        Tool.Vignette -> vignette
        Tool.Glow -> glow
    }

    fun with(tool: Tool, value: Float) = when (tool) {
        Tool.Strength -> copy(strength = value)
        Tool.Exposure -> copy(exposure = value)
        Tool.Contrast -> copy(contrast = value)
        Tool.Saturation -> copy(saturation = value)
        Tool.Warmth -> copy(warmth = value)
        Tool.Highlights -> copy(highlights = value)
        Tool.Shadows -> copy(shadows = value)
        Tool.Vignette -> copy(vignette = value)
        Tool.Glow -> copy(glow = value)
    }
}
