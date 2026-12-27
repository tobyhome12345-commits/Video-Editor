package com.skygrade.app.grade

import kotlin.math.min

/** A place in the picture. It's measured from the top left. */
data class Edges(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    fun towards(to: Edges, part: Float) = Edges(
        left + (to.left - left) * part, top + (to.top - top) * part, right + (to.right - right) * part, bottom + (to.bottom - bottom) * part)

    /** The same in parts of a [width] and a [height]. */
    fun over(width: Float, height: Float) = Edges(left / width, top / height, right / width, bottom / height)

    companion object { val Whole = Edges(0f, 0f, 1f, 1f) }
}

/**
 * What goes around the picture. The ones with a [hint] have a place for words, and the hint is what to write there.
 * The ones that [fit] cover the edges, so the picture shrinks a little to fit inside. The others are drawn on it.
 */
enum class BorderStyle(val label: String, val fit: Boolean, val hint: String? = null) {
    Off("No border", false),
    Line("Fine line", false),
    White("White", true),
    Round("Rounded", true),
    Caption("Line with words", false, "Something short, like a place"),
    Gallery("Gallery", true, "The name of your picture"),
    Print("Photo print", true, "Something to remember it by"),
    Strip("Film strip", true, "Printed along the film"),
    Finder("Viewfinder", false, "Your name, or where you are");

    val hasText get() = hint != null
}

/** How thick it is, as a part of the picture's short side. */
enum class BorderSize(val label: String, val part: Float) { Thin("Thin", 0.032f), Medium("Medium", 0.05f), Thick("Thick", 0.078f) }

data class Border(val style: BorderStyle = BorderStyle.Off, val size: BorderSize = BorderSize.Medium, val text: String = "") {
    val on get() = style != BorderStyle.Off

    /** The unit that everything in a border is measured in, for a picture this big. */
    fun step(width: Float, height: Float) = min(width, height) * size.part

    /** What's left inside it. [width] and [height] are only the part between the film bars, so a border never goes under them. */
    fun inside(width: Float, height: Float): Edges {
        val t = step(width, height)
        fun inset(sides: Float, top: Float = sides, bottom: Float = top) = Edges(sides * t, top * t, width - sides * t, height - bottom * t)
        return when (style) {
            BorderStyle.Off -> inset(0f)
            BorderStyle.Line, BorderStyle.White, BorderStyle.Round, BorderStyle.Caption, BorderStyle.Finder -> inset(1f)
            BorderStyle.Gallery -> inset(1.2f, 1.2f, 2.8f)
            BorderStyle.Print -> inset(1f, 1f, 3.2f)
            BorderStyle.Strip -> inset(0.5f, 1.9f)
        }
    }
}

/** The border on a frame, while it moves from one shape to another. [drawn] is the one you see until then. */
class BorderMove(val to: Border, val from: Border = to, val part: Float = 1f, val drawn: Border = to) {
    /** What's inside it right now, in parts of the picture between the film bars. */
    fun inside(width: Float, height: Float) = between(width, height) { true }

    /** The part of that where the picture has to be. */
    fun picture(width: Float, height: Float) = between(width, height) { it.style.fit }

    private fun between(width: Float, height: Float, counts: (Border) -> Boolean): Edges {
        fun of(border: Border) = if (border.on && counts(border)) border.inside(width, height).over(width, height) else Edges.Whole
        return of(from).towards(of(to), part)
    }
}

/**
 * How the picture has to move to fill the space inside a border: it gets [size] times as big, with its middle at [x] and
 * [y]. It keeps its shape, so a little may go under the border.
 */
class Fit(val size: Float, val x: Float, val y: Float) {
    companion object {
        /** Where the picture ends up in a frame of this shape, once nothing moves any more. */
        fun of(bars: FilmBars, border: Border, aspect: Float): Fit {
            // Bars that show the picture through them need all of it, and so does a border that's drawn on it.
            if (!border.on || !border.style.fit || bars.on && (bars.style == BarStyle.Soft || bars.style == BarStyle.Glass)) return Fit(1f, 0.5f, 0.5f)
            val keep = if (bars.on) bars.size.keep(aspect) else 1f
            val e = border.inside(aspect, keep).over(aspect, keep)
            return into(Edges(e.left, 0.5f + (e.top - 0.5f) * keep, e.right, 0.5f + (e.bottom - 0.5f) * keep))
        }

        /** [space] is in parts of the whole frame, bars and all. */
        fun into(space: Edges): Fit {
            val size = maxOf(space.width, space.height)
            return if (size >= 1f) Fit(1f, 0.5f, 0.5f) else Fit(size, (space.left + space.right) / 2, (space.top + space.bottom) / 2)
        }
    }
}
