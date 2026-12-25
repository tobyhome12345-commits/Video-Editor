package com.skygrade.app.grade

import kotlin.math.abs

/**
 * The colours that can be changed on their own. [middle] is where they sit on the colour wheel (of Oklab, in degrees).
 *
 * They're tuned to turn a faint sunset golden, and for the orange and teal of films.
 */
enum class Hue(
    val label: String, val middle: Float,
    /** For its button. */
    val rgb: Long,
    /** How much richer the palest parts can get. Sunsets are often really pale, so the warm colours get the most. */
    val boost: Float = 1.6f,
    /** How far it leans towards gold when it gets richer, in degrees. Without this, a pale sunset turns pink. */
    val gold: Float = 0f,
    /** How far it can go towards the colour before it, as a part of the way there. */
    val back: Float = 0.45f,
) {
    Red("Red", 25f, 0xFFF25C54, boost = 1.8f, gold = 5f),
    Orange("Orange", 58f, 0xFFF79A45, boost = 3.2f, gold = 8f),
    Yellow("Yellow", 95f, 0xFFF2D544, boost = 2.2f),
    Green("Green", 138f, 0xFF62C95A),
    Aqua("Aqua", 200f, 0xFF45CFD6),

    /** Goes further back than the others, all the way to teal. */
    Blue("Blue", 255f, 0xFF5A9BFA, back = 0.65f),
    Purple("Purple", 318f, 0xFFC07BEE),
}

/** What to change about a colour. */
enum class HuePart(val label: String) {
    /** Towards the colour before or after it. */
    Shade("Shade"),
    Richness("Richness"),
    Brightness("Brightness"),
}

/** The sliders for single colours, all from -1 to 1. Never changed in place. */
data class ColourMix(val values: List<Float> = NOTHING) {
    val active get() = values.any { it != 0f }

    operator fun get(hue: Hue, part: HuePart) = values[place(hue, part)]
    fun changed(hue: Hue) = HuePart.entries.any { this[hue, it] != 0f }
    fun with(hue: Hue, part: HuePart, value: Float) = ColourMix(values.toMutableList().also { it[place(hue, part)] = value })

    /**
     * For the shader: how far each colour turns, in degrees, then how much richer pale parts get (or from 0 to -1, how
     * much colour goes away), then brightness.
     */
    fun forShader() = FloatArray(values.size).also { out ->
        // Starts gently, so a small slide is only a nudge. The strong part is near the end.
        fun soft(hue: Hue, part: HuePart) = this[hue, part].let { it * (0.3f + 0.7f * abs(it)) }
        for (hue in Hue.entries) {
            val shade = soft(hue, HuePart.Shade)
            val rich = soft(hue, HuePart.Richness)
            // Stopping before the next colour keeps the order of the rainbow, so a smooth sky stays smooth.
            val next = Hue.entries[(hue.ordinal + if (shade > 0) 1 else Hue.entries.size - 1) % Hue.entries.size]
            val gap = ((if (shade > 0) next.middle - hue.middle else hue.middle - next.middle) + 360f) % 360f
            out[place(hue, HuePart.Shade)] = shade * gap * (if (shade < 0) hue.back else 0.45f) + hue.gold * maxOf(rich, 0f)
            out[place(hue, HuePart.Richness)] = if (rich > 0) rich * hue.boost else rich
            out[place(hue, HuePart.Brightness)] = soft(hue, HuePart.Brightness)
        }
    }

    companion object {
        private val NOTHING = List(Hue.entries.size * HuePart.entries.size) { 0f }
        private fun place(hue: Hue, part: HuePart) = hue.ordinal * HuePart.entries.size + part.ordinal

        /** What [values] was, or nothing if it's from another version of the app. */
        fun of(values: FloatArray?) = if (values?.size == NOTHING.size) ColourMix(values.toList()) else ColourMix()
    }
}
