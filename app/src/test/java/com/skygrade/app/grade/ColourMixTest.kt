package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Test

class ColourMixTest {
    @Test fun eachSliderHasItsOwnPlace() {
        assertFalse(ColourMix().active)
        for (hue in Hue.entries) for (part in HuePart.entries) {
            val mix = ColourMix().with(hue, part, 0.5f)
            assertTrue(mix.active && Adjustments(mix = mix).active)
            for (h in Hue.entries) for (p in HuePart.entries) assertEquals(if (h == hue && p == part) 0.5f else 0f, mix[h, p], 0f)
            assertEquals(ColourMix(), mix.with(hue, part, 0f))
            assertEquals(mix, ColourMix.of(mix.values.toFloatArray()))
        }
        assertEquals(ColourMix(), ColourMix.of(null))
        assertEquals(ColourMix(), ColourMix.of(FloatArray(4)))
    }

    @Test fun aSmallSlideIsOnlyANudge() {
        for (part in HuePart.entries) {
            fun strength(value: Float) = ColourMix().with(Hue.Blue, part, value).forShader()[Hue.Blue.ordinal * 3 + part.ordinal]
            val full = strength(1f)
            assertTrue(strength(0.2f) / full < 0.1f)
            for (step in 1..100) assertTrue("always a bit more", strength(step / 100f) / full > strength((step - 1) / 100f) / full)
        }
    }

    /** Also from purple round to red, where the wheel starts again. */
    @Test fun shadesStopBeforeTheNextColour() {
        fun turn(hue: Hue, value: Float) = ColourMix().with(hue, HuePart.Shade, value).forShader()[hue.ordinal * 3]
        assertEquals(0.45f * 62, turn(Hue.Green, 1f), 1e-3f)
        assertEquals(-0.45f * 43, turn(Hue.Green, -1f), 1e-3f)
        assertEquals(0.325f * 0.45f * 67, turn(Hue.Purple, 0.5f), 1e-3f)
        assertEquals(-0.45f * 67, turn(Hue.Red, -1f), 1e-3f)
        assertEquals(-0.65f * 55, turn(Hue.Blue, -1f), 1e-3f)
    }

    /** Richer never makes a colour that's already richer end up paler than one that wasn't, or skies would show edges. */
    @Test fun richerKeepsTheOrder() {
        for (hue in Hue.entries) {
            val more = ColourMix().with(hue, HuePart.Richness, 1f).forShader()[hue.ordinal * 3 + 1]
            var last = -1f
            for (i in 0..400) { val c = i / 1000f; val new = c * (1 + more / (1 + c * c / 0.0064f)); assertTrue(new > last); last = new }
        }
    }

    @Test fun orangeTurnsAFaintSunsetGolden() {
        val sunset = ColourMix().with(Hue.Orange, HuePart.Richness, 1f).forShader()
        assertEquals(8f, sunset[Hue.Orange.ordinal * 3], 1e-3f)
        assertEquals("less colour doesn't turn it", 0f, ColourMix().with(Hue.Orange, HuePart.Richness, -1f).forShader()[Hue.Orange.ordinal * 3], 0f)
    }
}
