package com.skygrade.app.grade

import kotlin.math.roundToInt

/** What film bars look like. The shader in [GradeEffect] knows each one by its place in this list. */
enum class BarStyle(val label: String) {
    Off("Off"),
    Black("Black"),
    White("White"),

    /** Black that fades into the picture. */
    Soft("Soft"),

    /** Dark glass, with the picture still showing through. */
    Glass("Glass"),

    /** No bars: the saved video really is wider. The preview shows it with black ones, as the app is black around it. */
    Crop("Crop"),
}

/** How wide the picture between the bars looks, as its width divided by its height. These are the shapes that films use. */
enum class BarSize(val label: String, val shape: Float) {
    Slim("Slim", 1.85f),
    Wide("Wide", 2f),
    Cinema("Cinema", 2.39f),
    Ultra("Ultra", 2.76f);

    /** How much of the height stays in view, for a picture with this [aspect]. Upright clips get bars as if they were 16:9. */
    fun keep(aspect: Float) = ((if (aspect < 1f) 16f / 9f else aspect) / shape).coerceAtMost(1f)

    /** The same in rows of pixels. Video encoders work in blocks, so it's always a whole number of those. */
    fun rows(width: Int, height: Int): Int {
        val keep = keep(width.toFloat() / height)
        return if (keep == 1f) height else (height * keep / 8).roundToInt() * 8
    }
}

data class FilmBars(val style: BarStyle = BarStyle.Off, val size: BarSize = BarSize.Cinema) {
    val on get() = style != BarStyle.Off

    /** Whether a clip with this [aspect] gets saved in another shape. One that's already that wide stays as it is. */
    fun crops(aspect: Float) = style == BarStyle.Crop && size.keep(aspect) < 1f
}

/** The bars on a frame, while they move from one size to another. Null is no bars. */
class BarMove(val style: BarStyle, val to: BarSize?, val from: BarSize? = to, val part: Float = 1f) {
    constructor(bars: FilmBars) : this(bars.style, bars.size.takeIf { bars.on })

    /** How much of the height the bars cover together, from 0 to 1. */
    fun cut(width: Int, height: Int): Float {
        fun cut(size: BarSize?) = if (size == null || height == 0) 0f else 1f - size.rows(width, height).toFloat() / height
        return cut(from) + (cut(to) - cut(from)) * part
    }
}
