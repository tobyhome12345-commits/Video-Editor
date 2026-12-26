package com.skygrade.app.grade

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Draws borders and titles, as see-through pictures that [GradeEffect] lays over the video. */
class Lettering(private val fontOf: (TitleFont) -> Typeface) {
    private val fonts = HashMap<TitleFont, Typeface>()
    private fun font(which: TitleFont) = fonts.getOrPut(which) { fontOf(which) }

    private fun words(font: TitleFont, size: Float, ink: Int, spacing: Float) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font(font)
        textSize = size
        color = ink
        letterSpacing = spacing
    }

    /** Smaller if that's what it takes to fit. */
    private fun Paint.within(text: String, width: Float) = apply {
        val wide = measureText(text)
        if (wide > width && wide > 0) textSize *= max(width, 1f) / wide
    }

    /** Where to start writing, so that capitals are centred on [y]. */
    private fun Paint.base(y: Float): Float {
        val fm = fontMetrics
        return y - (fm.ascent * 0.72f) / 2
    }

    private fun Paint.lift(size: Float) = apply { setShadowLayer(size, 0f, size * 0.15f, SHADE) }

    /** [width] and [height] are the part of the video between the film bars. */
    fun border(border: Border, width: Int, height: Int): Bitmap = createBitmap(width, height).also { bitmap ->
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val t = border.step(w, h)
        val inside = border.inside(w, h).run { RectF(left, top, right, bottom) }
        val text = border.text.trim().replace('\n', ' ')
        val thin = max(min(w, h) * 0.0028f, 1.5f)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = thin; color = Color.WHITE }

        /** Everything but a hole for the picture. */
        fun mat(color: Int, round: Float = 0f) = canvas.drawPath(Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, w, h, Path.Direction.CW)
            // Whole pixels, or the edge would be blurry.
            val hole = RectF(inside.left.roundToInt().toFloat(), inside.top.roundToInt().toFloat(), inside.right.roundToInt().toFloat(), inside.bottom.roundToInt().toFloat())
            addRoundRect(hole, round, round, Path.Direction.CW)
        }, Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color })

        when (border.style) {
            BorderStyle.Off -> {}
            BorderStyle.Line -> canvas.drawRect(inside, line.lift(thin * 2))
            BorderStyle.White -> mat(Color.WHITE)
            BorderStyle.Black -> mat(Color.BLACK)
            BorderStyle.Round -> mat(Color.BLACK, t * 1.5f)

            BorderStyle.Caption -> {
                val ink = words(TitleFont.Clean, max(t * 0.8f, min(w, h) * 0.036f), Color.WHITE, 0.32f)
                val said = text.uppercase()
                ink.within(said, inside.width() * 0.8f).lift(ink.textSize * 0.35f)
                // The line makes room for the words.
                val gap = if (said.isEmpty()) 0f else ink.measureText(said) / 2 + ink.textSize * 0.55f
                canvas.drawPath(Path().apply {
                    val middle = inside.centerX()
                    moveTo(middle - gap, inside.bottom)
                    lineTo(inside.left, inside.bottom)
                    lineTo(inside.left, inside.top)
                    lineTo(inside.right, inside.top)
                    lineTo(inside.right, inside.bottom)
                    if (gap > 0) lineTo(middle + gap, inside.bottom) else close()
                }, line.lift(thin * 2))
                // The space after the last letter doesn't count.
                canvas.drawText(said, inside.centerX() - (ink.measureText(said) - ink.textSize * ink.letterSpacing) / 2, ink.base(inside.bottom), ink)
            }

            BorderStyle.Gallery -> {
                mat(PAPER)
                val away = t * 0.22f
                canvas.drawRect(inside.left - away, inside.top - away, inside.right + away, inside.bottom + away, line.apply { color = 0xFFB9B1A2.toInt(); strokeWidth = thin * 0.8f })
                val ink = words(TitleFont.Classic, t * 0.78f, 0xFF3B3731.toInt(), 0.16f).within(text, inside.width() * 0.9f)
                canvas.drawText(text, (w - ink.measureText(text) + ink.textSize * ink.letterSpacing) / 2, ink.base((inside.bottom + away + h) / 2), ink)
            }

            BorderStyle.Print -> {
                mat(0xFFFBFAF6.toInt())
                canvas.drawRect(inside, line.apply { color = 0x22000000 })
                val ink = words(TitleFont.Hand, t * 1.9f, 0xFF2D2E38.toInt(), 0f).within(text, inside.width() * 0.92f)
                val y = (inside.bottom + h) / 2
                // Nobody writes perfectly straight.
                canvas.withRotation(-0.8f, w / 2, y) { drawText(text, (w - ink.measureText(text)) / 2, ink.base(y), ink) }
            }

            BorderStyle.Strip -> {
                mat(0xFF0B0A09.toInt(), t * 0.22f)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE9E4DA.toInt() }
                val count = (w / (t * 0.98f)).roundToInt()
                val each = w / count
                val ink = words(TitleFont.Clean, t * 0.56f, 0xFFD79A4A.toInt(), 0.14f)
                for (y in listOf(t * 0.62f, h - t * 0.62f)) for (i in 0 until count) {
                    val x = each * (i + 0.5f)
                    canvas.drawRoundRect(x - each * 0.24f, y - t * 0.31f, x + each * 0.24f, y + t * 0.31f, t * 0.1f, t * 0.1f, hole)
                }
                // Like the edge of real film: what it is, and a number for each picture.
                val said = text.uppercase()
                val high = ink.base(t * 1.42f)
                val low = ink.base(h - t * 1.42f)
                ink.within(said, inside.width() * 0.8f)
                canvas.drawText(said, inside.left + t, high, ink)
                ink.textSize = t * 0.56f
                canvas.drawText("24", inside.right - t - ink.measureText("24"), high, ink)
                canvas.drawText("24A", inside.left + t, low, ink)
                canvas.drawText("25", inside.right - t - ink.measureText("25"), low, ink)
            }

            BorderStyle.Finder -> {
                line.strokeWidth = thin * 1.5f
                line.strokeCap = Paint.Cap.SQUARE
                line.lift(thin * 2)
                val arm = min(w, h) * 0.09f
                for (x in listOf(inside.left, inside.right)) for (y in listOf(inside.top, inside.bottom)) canvas.drawPath(Path().apply {
                    moveTo(x + if (x == inside.left) arm else -arm, y)
                    lineTo(x, y)
                    lineTo(x, y + if (y == inside.top) arm else -arm)
                }, line)
                val size = max(t * 0.8f, min(w, h) * 0.038f)
                val ink = words(TitleFont.Clean, size, Color.WHITE, 0.1f).lift(size * 0.35f)
                val left = inside.left + size * 0.9f
                val y = inside.top + size * 1.25f
                canvas.drawCircle(left + size * 0.3f, y, size * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD8483C.toInt() }.lift(size * 0.35f))
                canvas.drawText("REC", left + size * 0.95f, ink.base(y), ink)
                ink.within(text, inside.width() - size * 1.8f)
                canvas.drawText(text, left, ink.base(inside.bottom - size * 1.25f), ink)
            }
        }
    }

    /**
     * Only as big as the words are. [short] is the video's short side, and it stays within [width] and [height].
     * There's a bit of room around the words for their shadow.
     */
    fun title(title: Title, short: Float, width: Float, height: Float): Bitmap {
        val lines = title.text.trim().lines().take(Title.MOST_LINES)
        val big = short * title.size.part * title.font.height
        fun paints(scale: Float) = lines.mapIndexed { i, line ->
            (if (i == 0) words(title.font, big * scale, Color.WHITE, when (title.font) { TitleFont.Classic -> 0.07f; TitleFont.Bold -> 0.05f; TitleFont.Clean -> 0.02f; TitleFont.Hand -> 0f })
            else words(if (title.font == TitleFont.Hand) TitleFont.Hand else TitleFont.Clean, big / title.font.height * (if (title.font == TitleFont.Hand) 0.58f else 0.4f) * scale, Color.WHITE, if (title.font == TitleFont.Hand) 0f else 0.14f)
            ).within(line, width)
        }
        fun Paint.tall() = (fontMetrics.descent - fontMetrics.ascent) * 0.92f
        val first = paints(1f)
        val room = first.sumOf { it.tall().toDouble() }.toFloat()
        val paints = if (room > height) paints(height / room) else first
        val edge = paints[0].textSize * 0.22f
        val wide = paints.indices.maxOf { paints[it].measureText(lines[it]) }
        val bitmap = createBitmap((wide + edge * 2).roundToInt().coerceAtLeast(1), (paints.sumOf { it.tall().toDouble() } + edge * 2).roundToInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        var y = edge
        for ((i, paint) in paints.withIndex()) {
            val x = (bitmap.width - paint.measureText(lines[i]) + paint.textSize * paint.letterSpacing) / 2
            canvas.drawText(lines[i], x, y - paint.fontMetrics.ascent * 0.96f, paint.lift(paint.textSize * 0.16f))
            y += paint.tall()
        }
        return bitmap
    }

    private companion object {
        const val PAPER = 0xFFF4F0E8.toInt()
        const val SHADE = 0xB4000000.toInt()
    }
}
