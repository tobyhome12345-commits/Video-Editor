package com.skygrade.app.grade

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** A number that a slider can change. */
interface Knob {
    val label: String
    val min: Float
    val max: Float
    val default: Float

    /** Rounds to a tidy number, and makes it easy to land exactly on [default]. */
    fun snap(value: Float): Float

    fun text(value: Float): String

    /** Whether it only goes one way from the left end, instead of both ways from the middle. */
    val oneWay get() = min == 0f
}

/** The sliders for tilt-shift. All but [Angle] are parts of 100. */
enum class MiniTool(override val label: String, override val min: Float, override val max: Float, override val default: Float) : Knob {
    /** How strong the blur gets. */
    Blur("Blur", 0f, 1f, 0.5f),

    /** How much of the picture is blurry at the top, and at the bottom. */
    Top("Top", 0f, 0.9f, 0.4f),
    Bottom("Bottom", 0f, 0.9f, 0.28f),

    /** How slowly sharp turns into blurry. */
    Fade("Fade", 0f, 1f, 0.5f),

    /** In degrees, for a street or a coast that runs across the picture at an angle. */
    Angle("Angle", -45f, 45f, 0f),

    /** Bright paint, like on a model. */
    Paint("Vivid", 0f, 1f, 0.5f);

    private val step get() = if (this == Angle) 1f else 0.01f

    override fun snap(value: Float): Float {
        val tidy = ((value / step).roundToInt() * step).coerceIn(min, max)
        return if (abs(tidy - default) < (max - min) * 0.012f) default else tidy
    }

    override fun text(value: Float): String {
        val n = (value / step).roundToInt()
        return if (this == Angle) (if (n < 0) "\u2212" else "") + "${abs(n)}°" else "$n"
    }
}

/** How things move. Real models are filmed photo by photo, so holding each picture for a moment looks like that. */
enum class Steps(val label: String, val short: String, val perSecond: Int) {
    Smooth("Smooth", "Smooth", 0), Choppy("Choppy", "Choppy", 15), StopMotion("Stop motion", "Stop-mo", 10)
}

/**
 * Makes a real place look like a tiny model: only a band across the picture is sharp, like when a camera is very close
 * to something small, and the colours look painted. For [Film.TiltShift], and drawn by [TiltShift].
 */
data class Miniature(
    val blur: Float = MiniTool.Blur.default,
    val top: Float = MiniTool.Top.default,
    val bottom: Float = MiniTool.Bottom.default,
    val fade: Float = MiniTool.Fade.default,
    val angle: Float = MiniTool.Angle.default,
    val paint: Float = MiniTool.Paint.default,
    val steps: Steps = Steps.Smooth,
    /** How many times faster everything goes, one of [SPEEDS]. Small things look quick. */
    val speed: Int = 1,
) {
    /** Whether it changes how a frame looks. */
    val active get() = blurs || paint > 0f

    val blurs get() = blur > 0f && (top > 0f || bottom > 0f)

    operator fun get(tool: MiniTool) = when (tool) {
        MiniTool.Blur -> blur
        MiniTool.Top -> top
        MiniTool.Bottom -> bottom
        MiniTool.Fade -> fade
        MiniTool.Angle -> angle
        MiniTool.Paint -> paint
    }

    /** The top and the bottom never meet: the one that isn't being moved stays put. */
    fun with(tool: MiniTool, value: Float): Miniature {
        val v = value.coerceIn(tool.min, tool.max)
        return when (tool) {
            MiniTool.Blur -> copy(blur = v)
            MiniTool.Top -> copy(top = v.coerceAtMost(max(1f - SHARPEST - bottom, 0f)))
            MiniTool.Bottom -> copy(bottom = v.coerceAtMost(max(1f - SHARPEST - top, 0f)))
            MiniTool.Fade -> copy(fade = v)
            MiniTool.Angle -> copy(angle = v)
            MiniTool.Paint -> copy(paint = v)
        }
    }

    /** Which picture of the stop motion is due, at a time in the finished video. A little early, because times are rounded. */
    fun step(timeUs: Long): Long = Math.floorDiv((timeUs + 4000) * steps.perSecond, 1_000_000L)

    companion object {
        /** The thinnest that the sharp band gets, as a part of the height. */
        const val SHARPEST = 0.04f

        val SPEEDS = listOf(1, 2, 4)
    }
}
