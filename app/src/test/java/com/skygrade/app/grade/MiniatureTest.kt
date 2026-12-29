package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Test

class MiniatureTest {
    @Test fun theBlurNeverSwallowsEverything() {
        val high = Miniature().with(MiniTool.Top, 0.9f).with(MiniTool.Bottom, 0.9f)
        assertEquals("the one that isn't moved stays", 1f - Miniature.SHARPEST, high.top + high.bottom, 1e-5f)
        assertEquals(0.68f, high.top, 1e-5f) // as far as the bottom let it
        val only = Miniature().with(MiniTool.Bottom, 0f).with(MiniTool.Top, 5f)
        assertEquals(0.9f, only.top, 0f)
        for (tool in MiniTool.entries) assertEquals("$tool", tool.default, Miniature()[tool], 0f)
    }

    @Test fun nothingToDrawWhenEverythingIsOff() {
        assertTrue(Miniature().active)
        assertFalse(Miniature(blur = 0f, paint = 0f).active)
        assertFalse(Miniature(top = 0f, bottom = 0f, paint = 0f).active)
        assertFalse(Miniature(top = 0f, bottom = 0f).blurs)
    }

    @Test fun stopMotionStepsAreEven() {
        val look = Miniature(steps = Steps.Choppy)
        for (rate in listOf(30.0, 60.0, 30000 / 1001.0, 60000 / 1001.0)) {
            // How many frames each picture stays, over ten seconds.
            val steps = (0 until (rate * 10).toInt()).groupingBy { look.step((it * 1e6 / rate).toLong()) }.eachCount().values.toList().dropLast(1)
            val usual = Math.round(rate / 15).toInt()
            assertTrue("$rate: $steps", steps.count { it != usual } <= 1 && steps.all { it in usual - 1..usual + 1 })
        }
    }

    @Test fun theLinesFollowThePicture() {
        for (bars in listOf(FilmBars(), FilmBars(BarStyle.Crop, BarSize.Cinema), FilmBars(BarStyle.Soft, BarSize.Cinema))) for (style in BorderStyle.entries) {
            val border = Border(style)
            val fit = Fit.of(bars, border, 1920f / 1080)
            val rows = if (bars.on) bars.size.rows(1920, 1080) else 1080
            val cut = 1f - rows / 1080f
            val e = BorderMove(border).picture(1920f, rows.toFloat())
            val real = Fit.into(Edges(e.left, cut / 2 + e.top * (1 - cut), e.right, cut / 2 + e.bottom * (1 - cut)))
            assertEquals("$bars, $style", if (border.style.fit) real.size else 1f, fit.size, 0.004f)
            assertEquals("$bars, $style", if (border.style.fit) real.y else 0.5f, fit.y, 0.004f)
        }
    }
}
