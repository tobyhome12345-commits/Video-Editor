package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Test

class BorderTest {
    private val videos = listOf(3840 to 2160, 3840 to 2880, 1080 to 1920, 2704 to 1520, 640 to 360)

    @Test fun thePictureAlwaysFillsWhatsInsideTheBorder() {
        for ((w, h) in videos) for (bars in listOf(null) + BarSize.entries) for (style in BorderStyle.entries) for (size in BorderSize.entries) {
            val what = "$w x $h, $bars, $style, $size"
            val rows = bars?.rows(w, h) ?: h
            val cut = 1f - rows.toFloat() / h
            val inside = Border(style, size).inside(w.toFloat(), rows.toFloat()).over(w.toFloat(), rows.toFloat())
            assertTrue("$what leaves ${inside.width} x ${inside.height}", inside.width > 0.75f && inside.height > 0.6f)
            assertTrue(what, inside.left >= 0f && inside.top >= 0f && inside.right <= 1f && inside.bottom <= 1f)
            val space = Edges(inside.left, cut / 2 + inside.top * (1 - cut), inside.right, cut / 2 + inside.bottom * (1 - cut))
            val fit = Fit.into(space)
            assertTrue(what, fit.size in 0.75f..1f)
            assertTrue(what, fit.x - fit.size / 2 <= space.left + 1e-5f && fit.x + fit.size / 2 >= space.right - 1e-5f)
            assertTrue(what, fit.y - fit.size / 2 <= space.top + 1e-5f && fit.y + fit.size / 2 >= space.bottom - 1e-5f)
        }
        assertEquals(Edges.Whole, BorderMove(Border()).inside(1920f, 1080f))
    }

    @Test fun onlyBordersThatCoverTheEdgesMoveThePicture() {
        for (style in BorderStyle.entries) assertEquals("$style", style.fit, BorderMove(Border(style)).picture(1920f, 1080f) != Edges.Whole)
        // Halfway in, half of the room is taken.
        val whole = Border(BorderStyle.White).inside(1000f, 1000f)
        assertEquals(whole.left / 2000, BorderMove(Border(BorderStyle.White), Border(), 0.5f).inside(1000f, 1000f).left, 1e-6f)
    }

    @Test fun titlesShowWhenTheyShould() {
        val second = 1_000_000L
        val start = Title("Hi", time = TitleTime.Start)
        val end = Title("Hi", time = TitleTime.End)
        // The kept part goes from 10 to 30 seconds.
        fun Title.at(s: Double) = shown((s * second).toLong(), 10 * second, 30 * second)
        assertEquals(1f, Title("Hi").at(20.0), 0f)
        assertEquals(listOf(0f, 1f, 1f, 0f, 0f), listOf(10.0, 11.0, 13.0, 14.0, 20.0).map { start.at(it) })
        assertEquals(listOf(0f, 0f, 1f, 1f), listOf(10.0, 26.0, 27.0, 30.0).map { end.at(it) })
        assertEquals(0.5f, start.at(10.35), 0.01f)
        // It also fits in a clip that's shorter than a title.
        assertEquals(1f, start.shown(second / 2, 0, second), 0f)
        assertFalse(Title("  \n ").on)
    }
}
