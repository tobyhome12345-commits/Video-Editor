package com.skygrade.app.gyro

import org.junit.Assert.*
import org.junit.Test

class StabStyleTest {

    @Test fun theDefaultIsNatural() = assertEquals(StabSettings(), StabStyle.Natural.with(StabSettings()))

    @Test fun aStyleKeepsWhatBelongsToTheClip() {
        val now = StabSettings(steadyZoom = true, gyroDelayMs = -35, lensLook = LensLook.Curvy, straighten = 2.5f, turning = 0.2f)
        for (style in StabStyle.entries) {
            val then = style.with(now)
            assertEquals(style, StabStyle.of(then))
            assertEquals(listOf(true, -35, LensLook.Curvy, 2.5f), listOf(then.steadyZoom, then.gyroDelayMs, then.lensLook, then.straighten))
            assertEquals("only what the style is made of", then, style.with(then))
        }
    }

    @Test fun smoothnessIsNotPartOfTheStyle_butTheRestIs() {
        val cinematic = StabStyle.Cinematic.with(StabSettings())
        assertEquals(StabStyle.Cinematic, StabStyle.of(cinematic.copy(smoothness = 0.1f)))
        assertNull(StabStyle.of(cinematic.copy(zoomLimit = 10)))
        assertNull(StabStyle.of(StabStyle.Level.with(StabSettings()).copy(levelAmount = 0.5f)))
        // How level it is means nothing while that's off.
        assertEquals(StabStyle.Natural, StabStyle.of(StabSettings(levelAmount = 0.5f)))
    }
}
